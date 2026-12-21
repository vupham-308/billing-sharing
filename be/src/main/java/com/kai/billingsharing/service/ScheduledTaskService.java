package com.kai.billingsharing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.EmailType;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.dto.response.ManualSettlementResponse;
import com.kai.billingsharing.dto.response.PaymentRequestBreakdownResponse;
import com.kai.billingsharing.dto.response.PaymentRequestItemResponse;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.security.CustomUserDetails;
import com.kai.billingsharing.repository.*;
import com.kai.billingsharing.util.PaymentDescriptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduledTaskService {

    private final GroupRepository groupRepository;
    private final TransactionSharingMemberRepository sharingMemberRepository;
    private final PaymentRequestRepository paymentRequestRepository;
    private final PaymentInfoRepository paymentInfoRepository;
    private final StatementPeriodRepository statementPeriodRepository;
    private final EmailOutboxService emailOutboxService;
    private final EmailService emailService;
    private final TokenRepository tokenRepository;
    private final PaymentRequestService paymentRequestService;
    private final Clock businessClock;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** Khoản nợ ròng giữa 2 người trong một lần chốt sao kê. */
    private static class BilateralDebtEdge {
        User debtor;
        User creditor;
        long netAmount;
        long directDebtAmount;
        long grossDebt;
        Map<String, Object> originalDebtSource;
        List<Map<String, Object>> fullOffsetSources = new ArrayList<>();
        List<Map<String, Object>> fullTransferOutSources = new ArrayList<>();
        long nettedCredit;
        long transferredDebtAmount = 0L;
        long offsetCreditAmount = 0L;
        long cycleOffsetAmount = 0L;
        // Cạnh A→B chỉ chuyển một phần sang A→C: tổng tiền đã chuyển, phần không khớp
        // nguyên bill (remainder) và người nhận mới (C).
        long transferOutAmount = 0L;
        long transferOutRemainder = 0L;
        User transferOutCreditor;
        // Tên những người mà cạnh này nhận nợ thay (transferredDebtAmount) / được trả thay (offsetCreditAmount).
        Set<String> transferredFromNames = new LinkedHashSet<>();
        Set<String> offsetByNames = new LinkedHashSet<>();
        // Hóa đơn đứng sau từng khoản trả thay, để giải thích dòng tương ứng trên phần giải trình:
        // offsetSources: người khác nợ debtor và trả thẳng cho creditor (cộng lại = offsetCreditAmount);
        // transferSources: khoản debtor trả thay người khác (cộng lại = transferredDebtAmount).
        List<Map<String, Object>> offsetSources = new ArrayList<>();
        List<Map<String, Object>> transferSources = new ArrayList<>();
        // Bill của cạnh này đã chuyển nguyên vẹn sang yêu cầu trả thay của người khác.
        long movedBillAmount = 0L;
        Set<String> movedBillPayerNames = new LinkedHashSet<>();
        List<TransactionSharingMember> debtShares = new ArrayList<>();
        List<TransactionSharingMember> nettedShares = new ArrayList<>();
        // Share của các cạnh đã về 0 và được gộp vào cạnh này: đóng khi cạnh này được trả.
        List<TransactionSharingMember> transferredShares = new ArrayList<>();
        // Cạnh đã về 0 và được gộp vào cạnh nào (để chuyển theo kế hoạch giao dịch tạm).
        BilateralDebtEdge absorbedInto;
        // Vòng triệt tiêu hoàn toàn: bill đã đánh dấu PAID ngay lúc chốt sao kê.
        boolean settledNow;
        PaymentRequest savedPr;
    }

    /**
     * Giao dịch tạm "debtor nợ payer amount" cần tạo khi yêu cầu của {@code owner} hoàn tất
     * mà yêu cầu của {@code counterpart} chưa hoàn tất; tự xóa khi counterpart hoàn tất.
     * Nhờ vậy số dư suy ra từ các bill UNPAID luôn khớp số dư thực trong lúc chờ.
     */
    private record PlannedInterim(BilateralDebtEdge owner, BilateralDebtEdge counterpart, long amount,
                                  User payer, User debtor, String title) {
    }

    private static BilateralDebtEdge resolve(BilateralDebtEdge edge) {
        BilateralDebtEdge e = edge;
        while (e.absorbedInto != null) e = e.absorbedInto;
        return e;
    }

    /**
     * Chọn các bill có tổng lớn nhất nhưng không vượt {@code limit} (ưu tiên ít bill hơn khi bằng tiền).
     * Các bill này được chuyển nguyên vẹn sang yêu cầu trả thay, nên đóng ngay khi yêu cầu đó hoàn tất.
     */
    static List<TransactionSharingMember> pickBillsUpTo(List<TransactionSharingMember> bills, long limit) {
        List<TransactionSharingMember> fit = bills.stream()
                .filter(b -> b.getShareAmount() != null && b.getShareAmount() > 0 && b.getShareAmount() <= limit)
                .collect(Collectors.toList());
        List<TransactionSharingMember> picked = new ArrayList<>();
        if (fit.size() <= 16) {
            int bestMask = 0;
            long best = 0L;
            for (int mask = 1; mask < (1 << fit.size()); mask++) {
                long sum = 0L;
                for (int i = 0; i < fit.size(); i++) {
                    if ((mask & (1 << i)) != 0) sum += fit.get(i).getShareAmount();
                }
                if (sum > limit) continue;
                if (sum > best || (sum == best && Integer.bitCount(mask) < Integer.bitCount(bestMask))) {
                    best = sum;
                    bestMask = mask;
                }
            }
            for (int i = 0; i < fit.size(); i++) {
                if ((bestMask & (1 << i)) != 0) picked.add(fit.get(i));
            }
        } else {
            long remaining = limit;
            List<TransactionSharingMember> byAmount = new ArrayList<>(fit);
            byAmount.sort(Comparator.comparing(TransactionSharingMember::getShareAmount).reversed());
            for (TransactionSharingMember b : byAmount) {
                if (b.getShareAmount() <= remaining) {
                    picked.add(b);
                    remaining -= b.getShareAmount();
                }
            }
        }
        return picked;
    }

    /**
     * Chuyển các bill nợ của {@code from} khớp nguyên vẹn trong {@code limit} sang {@code to}
     * (đóng khi yêu cầu của {@code to} hoàn tất). Trả về tổng tiền các bill đã chuyển.
     */
    private static long moveBills(BilateralDebtEdge from, BilateralDebtEdge to, long limit) {
        List<TransactionSharingMember> picked = pickBillsUpTo(from.debtShares, limit);
        long pickedSum = picked.stream().mapToLong(TransactionSharingMember::getShareAmount).sum();
        from.debtShares.removeAll(picked);
        to.transferredShares.addAll(picked);
        from.grossDebt -= pickedSum;
        from.directDebtAmount -= pickedSum;
        if (pickedSum > 0) {
            from.movedBillAmount += pickedSum;
            from.movedBillPayerNames.add(to.debtor.getFullName());
        }
        return pickedSum;
    }

    private static Map<String, Object> itemJson(TransactionSharingMember share, boolean netted) {
        return Map.of(
                "transactionId", share.getTransaction().getId().toString(),
                "transactionTitle", share.getTransaction().getTitle(),
                "amount", share.getShareAmount(),
                "isNetted", netted
        );
    }

    /**
     * Một khoản trả thay trên phần giải trình: {@code person} nợ {@code counterpart}, lấy {@code amount}
     * từ khoản đó. {@code items} là các hóa đơn giữa hai người lúc chuyển (chiều ngược đánh dấu isNetted),
     * {@code debtTotal} là tổng ròng của chúng; amount có thể nhỏ hơn debtTotal khi chỉ chuyển một phần.
     */
    private static Map<String, Object> thirdPartySource(BilateralDebtEdge edge, long amount) {
        List<Map<String, Object>> items = new ArrayList<>();
        long total = 0L;
        for (TransactionSharingMember ds : edge.debtShares) {
            items.add(itemJson(ds, false));
            total += ds.getShareAmount();
        }
        for (TransactionSharingMember ns : edge.nettedShares) {
            items.add(itemJson(ns, true));
            total -= ns.getShareAmount();
        }
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("personName", edge.debtor.getFullName());
        source.put("counterpartName", edge.creditor.getFullName());
        source.put("amount", amount);
        source.put("debtTotal", total);
        source.put("items", items);
        return source;
    }

    private static boolean sameUser(User a, User b) {
        return a.getId().equals(b.getId());
    }

    private static BilateralDebtEdge findEdge(List<BilateralDebtEdge> edges, User debtor, User creditor) {
        for (BilateralDebtEdge e : edges) {
            // Cạnh đã gộp vào cạnh khác không được dùng lại: kế hoạch giao dịch tạm của nó đã đi theo cạnh nhận.
            if (e.absorbedInto != null) continue;
            if (sameUser(e.debtor, debtor) && sameUser(e.creditor, creditor)) return e;
        }
        return null;
    }

    private static List<TransactionSharingMember> edgeShares(BilateralDebtEdge e) {
        List<TransactionSharingMember> all = new ArrayList<>(e.debtShares);
        all.addAll(e.nettedShares);
        all.addAll(e.transferredShares);
        return all;
    }

    private static void clearShares(BilateralDebtEdge e) {
        e.debtShares = new ArrayList<>();
        e.nettedShares = new ArrayList<>();
        e.transferredShares = new ArrayList<>();
    }

    /**
     * Cạnh {@code from} đã về 0: mọi share của nó (cả chiều nợ, chiều ngược và share đã gộp trước đó)
     * chuyển sang {@code to}, để được đánh dấu PAID khi yêu cầu thanh toán của {@code to} hoàn tất.
     */
    private static void absorbShares(BilateralDebtEdge from, BilateralDebtEdge to) {
        to.transferredShares.addAll(edgeShares(from));
        clearShares(from);
        from.absorbedInto = to;
    }

    public static String formatPeriodTitle(LocalDateTime startDate, LocalDateTime endDate) {
        if (startDate == null || endDate == null) {
            return "Kỳ sao kê";
        }
        String startStr = startDate.getDayOfMonth() + "/" + startDate.getMonthValue();
        String endStr = endDate.getDayOfMonth() + "/" + endDate.getMonthValue();
        if (startDate.getYear() != endDate.getYear()) {
            startStr += "/" + startDate.getYear();
            endStr += "/" + endDate.getYear();
        }
        return "Kỳ sao kê " + startStr + " - " + endStr;
    }

    /**
     * Chạy vào 09:00 AM hàng ngày (UTC+7):
     * 1. Chỉ áp dụng cho các ngày từ 1 đến 27.
     * 2. Quản lý kỳ chuẩn xác (startDate lấy endDate kỳ trước, lưu snapshotJson).
     * 3. Mỗi PaymentRequest sinh đúng 1 mã VietQR riêng biệt kèm đúng số tiền (tuyệt đối không gộp).
     * 4. Ghi nhận vào EmailOutbox với type = STATEMENT.
     */
    @Scheduled(cron = "0 0 9 * * ?", zone = "Asia/Ho_Chi_Minh")
    @Transactional
    public void processMonthlyGroupSummary() {
        LocalDate todayDate = LocalDate.now(businessClock);
        int today = todayDate.getDayOfMonth();

        if (today < 1 || today > 27) {
            log.info("Ngày hôm nay ({}) không nằm trong khoảng chốt sao kê 1-27 hàng tháng, bỏ qua.", today);
            return;
        }

        log.info("Bắt đầu tiến trình 09:00 sáng tổng hợp sao kê nhóm cho ngày: {}", today);
        List<Group> groups = groupRepository.findBySummaryDayOfMonth(today);

        for (Group group : groups) {
            if (!group.isAutoSettleEnabled()) {
                continue;
            }
            try {
                processSummaryForGroup(group, todayDate.atTime(9, 0));
            } catch (Exception e) {
                log.error("Lỗi khi tổng hợp sao kê cho nhóm {}: {}", group.getName(), e.getMessage(), e);
            }
        }
    }

    @Transactional
    public ManualSettlementResponse settleGroupEarly(UUID groupId, CustomUserDetails currentUser) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", org.springframework.http.HttpStatus.NOT_FOUND));
        if (group.getCreatedBy() == null || !group.getCreatedBy().getId().equals(currentUser.getId())) {
            throw new AppException("Chỉ trưởng nhóm mới có quyền tất toán trước hạn", org.springframework.http.HttpStatus.FORBIDDEN);
        }

        LocalDateTime now = LocalDateTime.now(businessClock);
        statementPeriodRepository.findTopByGroupIdOrderByEndDateDesc(groupId)
                .filter(period -> period.getEndDate() != null
                        && period.getEndDate().toLocalDate().equals(now.toLocalDate()))
                .ifPresent(period -> {
                    throw new AppException("Nhóm đã được tất toán trong ngày hôm nay", org.springframework.http.HttpStatus.CONFLICT);
                });
        return processSummaryForGroup(group, now);
    }

    /**
     * Chạy tác vụ mà không ghi email sao kê vào outbox. Outbox dùng REQUIRES_NEW nên rollback
     * transaction bên ngoài không đủ để chặn email; dùng cho xem trước kết quả cấn trừ.
     */
    private static final ThreadLocal<Boolean> SUPPRESS_EMAILS = ThreadLocal.withInitial(() -> false);

    public <T> T withoutStatementEmails(java.util.function.Supplier<T> task) {
        SUPPRESS_EMAILS.set(true);
        try {
            return task.get();
        } finally {
            SUPPRESS_EMAILS.remove();
        }
    }

    /** Admin tất toán nhóm: như trưởng nhóm tất toán trước hạn nhưng không cần là trưởng nhóm. */
    @Transactional
    public ManualSettlementResponse settleGroupAsAdmin(UUID groupId) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", org.springframework.http.HttpStatus.NOT_FOUND));
        LocalDateTime now = LocalDateTime.now(businessClock);
        statementPeriodRepository.findTopByGroupIdOrderByEndDateDesc(groupId)
                .filter(period -> period.getEndDate() != null
                        && period.getEndDate().toLocalDate().equals(now.toLocalDate()))
                .ifPresent(period -> {
                    throw new AppException("Nhóm đã được tất toán trong ngày hôm nay", org.springframework.http.HttpStatus.CONFLICT);
                });
        return processSummaryForGroup(group, now);
    }

    public LocalDateTime businessNow() {
        return LocalDateTime.now(businessClock);
    }

    @Transactional
    public ManualSettlementResponse processSummaryForGroup(Group group, LocalDateTime endDate) {
        if (group.getDeletedAt() != null) throw new AppException("Nhóm đã bị xóa", org.springframework.http.HttpStatus.NOT_FOUND);
        int createdPaymentRequests = 0;
        int existingPaymentRequests = 0;
        // 1. Đồng bộ các khoản chi tiêu chưa thanh toán thành PaymentRequest PENDING (với cấn trừ nợ chéo 2 chiều)
        List<TransactionSharingMember> unpaidShares = sharingMemberRepository
                .findByTransactionGroupIdAndIsPaidFalse(group.getId());

        List<TransactionSharingMember> eligibleShares = new ArrayList<>();
        for (TransactionSharingMember share : unpaidShares) {
            if (Boolean.TRUE.equals(share.getTransaction().getIsAdjustment())) {
                continue;
            }
            if (paymentRequestRepository.existsBySharingMemberIdAndStatusIn(
                    share.getId(),
                    List.of(PaymentRequestStatus.PENDING, PaymentRequestStatus.WAITING_APPROVE)
            )) {
                existingPaymentRequests++;
            } else {
                eligibleShares.add(share);
            }
        }

        // Gom các khoản chi tiêu theo cặp 2 người (canonical pair: minId:maxId)
        Map<String, List<TransactionSharingMember>> pairMap = new LinkedHashMap<>();
        Map<UUID, User> userMap = new HashMap<>();

        for (TransactionSharingMember share : eligibleShares) {
            User creditor = share.getTransaction().getPayer();
            User debtor = share.getUser();
            if (creditor.getId().equals(debtor.getId())) continue;

            userMap.put(creditor.getId(), creditor);
            userMap.put(debtor.getId(), debtor);

            UUID u1 = debtor.getId();
            UUID u2 = creditor.getId();
            String pairKey = u1.compareTo(u2) < 0 ? (u1 + ":" + u2) : (u2 + ":" + u1);
            pairMap.computeIfAbsent(pairKey, k -> new ArrayList<>()).add(share);
        }

        // 1. Xác định mốc kỳ sao kê (StatementPeriod)
        Optional<StatementPeriod> lastPeriodOpt = statementPeriodRepository.findTopByGroupIdOrderByEndDateDesc(group.getId());
        LocalDateTime startDate = lastPeriodOpt.map(StatementPeriod::getEndDate)
                .orElse(group.getCreatedAt() != null ? group.getCreatedAt() : endDate.minusMonths(1).with(LocalTime.of(9, 0, 0)));
        int periodNumber = lastPeriodOpt.map(p -> p.getPeriodNumber() + 1).orElse(1);
        String periodDebtTitle = formatPeriodTitle(startDate, endDate);

        List<BilateralDebtEdge> debtEdges = new ArrayList<>();
        List<PlannedInterim> plannedInterims = new ArrayList<>();

        for (Map.Entry<String, List<TransactionSharingMember>> entry : pairMap.entrySet()) {
            String[] userIds = entry.getKey().split(":");
            UUID id1 = UUID.fromString(userIds[0]);
            UUID id2 = UUID.fromString(userIds[1]);
            User u1 = userMap.get(id1);
            User u2 = userMap.get(id2);

            List<TransactionSharingMember> shares1To2 = new ArrayList<>(); // u1 nợ u2
            List<TransactionSharingMember> shares2To1 = new ArrayList<>(); // u2 nợ u1
            long debt1To2 = 0L;
            long debt2To1 = 0L;

            for (TransactionSharingMember sm : entry.getValue()) {
                if (sm.getUser().getId().equals(id1) && sm.getTransaction().getPayer().getId().equals(id2)) {
                    shares1To2.add(sm);
                    debt1To2 += sm.getShareAmount();
                } else if (sm.getUser().getId().equals(id2) && sm.getTransaction().getPayer().getId().equals(id1)) {
                    shares2To1.add(sm);
                    debt2To1 += sm.getShareAmount();
                }
            }

            long netDiff = debt1To2 - debt2To1;

            if (netDiff == 0L) {
                // Cấn trừ hoàn toàn: 2 người nợ nhau bằng nhau (Net = 0)
                LocalDateTime now = LocalDateTime.now();
                for (TransactionSharingMember sm : entry.getValue()) {
                    sm.setIsPaid(true);
                    sm.setPaidAt(now);
                    sharingMemberRepository.save(sm);
                }
                log.info("Cấn trừ nợ chéo hoàn toàn (0 VND) giữa {} và {} trong nhóm {}", u1.getFullName(), u2.getFullName(), group.getName());
                continue;
            }

            BilateralDebtEdge edge = new BilateralDebtEdge();
            edge.debtor = netDiff > 0 ? u1 : u2;
            edge.creditor = netDiff > 0 ? u2 : u1;
            edge.netAmount = Math.abs(netDiff);
            edge.directDebtAmount = edge.netAmount;
            edge.grossDebt = netDiff > 0 ? debt1To2 : debt2To1;
            edge.nettedCredit = netDiff > 0 ? debt2To1 : debt1To2;
            edge.debtShares = netDiff > 0 ? shares1To2 : shares2To1;
            edge.nettedShares = netDiff > 0 ? shares2To1 : shares1To2;
            edge.originalDebtSource = thirdPartySource(edge, edge.netAmount);
            debtEdges.add(edge);
        }

        // Cấn trừ nợ đa phương: lặp đến khi ổn định (mỗi bước giảm tổng nợ nên luôn dừng).
        // 1. Triệt tiêu vòng 3 người A→B→C→A.
        // 2. Chuyển nợ A→B, B→C thành A→C (lặp lại nên xử lý được chuỗi dài và vòng 4+ người).
        boolean changed = true;
        while (changed) {
            changed = false;
            while (cancelOneCycle(debtEdges, plannedInterims, group)) {
                changed = true;
            }
            for (BilateralDebtEdge edgeAB : new ArrayList<>(debtEdges)) {
                if (edgeAB.netAmount <= 0) continue;
                for (BilateralDebtEdge edgeBC : new ArrayList<>(debtEdges)) {
                    if (edgeAB.netAmount <= 0) break;
                    if (edgeBC.netAmount <= 0 || !sameUser(edgeBC.debtor, edgeAB.creditor)) continue;
                    if (sameUser(edgeBC.creditor, edgeAB.debtor)) continue;
                    // C đang nợ A: đây là vòng, để bước triệt tiêu vòng xử lý (tránh chuyển khoản hai chiều).
                    BilateralDebtEdge edgeCA = findEdge(debtEdges, edgeBC.creditor, edgeAB.debtor);
                    if (edgeCA != null && edgeCA.netAmount > 0) continue;
                    transferDebt(debtEdges, plannedInterims, edgeAB, edgeBC,
                            Math.min(edgeAB.netAmount, edgeBC.netAmount));
                    changed = true;
                }
            }
        }

        List<BilateralDebtEdge> activeEdges = debtEdges.stream()
                .filter(e -> e.netAmount > 0)
                .collect(Collectors.toList());

        for (BilateralDebtEdge edge : activeEdges) {
            User debtor = edge.debtor;
            User creditor = edge.creditor;
            long netAmount = edge.netAmount;
            long grossDebt = edge.grossDebt;
            long nettedCredit = edge.nettedCredit;

            List<Map<String, Object>> debtItemsJson = new ArrayList<>();
            for (TransactionSharingMember ds : edge.debtShares) {
                debtItemsJson.add(itemJson(ds, false));
            }

            List<Map<String, Object>> nettedItemsJson = new ArrayList<>();
            for (TransactionSharingMember ns : edge.nettedShares) {
                nettedItemsJson.add(itemJson(ns, true));
            }

            // Xây dựng công thức giải trình chi tiết
            String formula;
            String nettingDetailNote = null;
            String extraTerms = (edge.cycleOffsetAmount > 0
                    ? " - " + EmailService.money(edge.cycleOffsetAmount) + "đ (Cấn trừ nợ vòng)"
                    : "")
                    + (edge.transferOutRemainder > 0
                    ? " - " + EmailService.money(edge.transferOutRemainder) + "đ (Chuyển sang trả "
                            + edge.transferOutCreditor.getFullName() + ")"
                    : "");
            String transferredFrom = String.join(", ", edge.transferredFromNames);
            String offsetBy = String.join(", ", edge.offsetByNames);
            if (edge.offsetCreditAmount > 0) {
                extraTerms += " - " + EmailService.money(edge.offsetCreditAmount) + "đ (Cấn trừ " + offsetBy + " trả thay)";
            }
            if (edge.transferredDebtAmount > 0) {
                // Ở row của người nhận nợ (Thành): không cần chú thích
                nettingDetailNote = null;
                formula = EmailService.money(edge.directDebtAmount) + "đ (Nợ gốc " + creditor.getFullName() + ")"
                        + extraTerms + " + "
                        + EmailService.money(edge.transferredDebtAmount) + "đ (Nhận nợ thay " + transferredFrom + ") = "
                        + EmailService.money(netAmount) + " VND";
            } else if (edge.offsetCreditAmount > 0) {
                // Ở row của người được giảm nợ (Minh): ghi rõ "Đã cấn trừ khoản nợ của [Tên]: -[Số tiền]đ"
                nettingDetailNote = "Đã cấn trừ khoản nợ của " + offsetBy + ": -" + EmailService.money(edge.offsetCreditAmount) + "đ";
                formula = EmailService.money(edge.directDebtAmount) + "đ (Nợ gốc " + creditor.getFullName() + ")"
                        + extraTerms + " = " + EmailService.money(netAmount) + " VND";
            } else if (nettedCredit > 0) {
                formula = EmailService.money(grossDebt) + "đ (Nợ gốc) - " + EmailService.money(nettedCredit) + "đ (Cấn trừ)"
                        + extraTerms + " = " + EmailService.money(netAmount) + " VND";
            } else if (!extraTerms.isEmpty()) {
                formula = EmailService.money(grossDebt) + "đ (Nợ gốc)" + extraTerms + " = " + EmailService.money(netAmount) + " VND";
            } else {
                formula = EmailService.money(netAmount) + " VND";
            }
            if (nettingDetailNote == null && edge.transferOutAmount > 0) {
                nettingDetailNote = "Đã chuyển " + EmailService.money(edge.transferOutAmount) + "đ sang trả "
                        + edge.transferOutCreditor.getFullName() + " thay " + creditor.getFullName();
            }
            if (nettingDetailNote == null && edge.movedBillAmount > 0) {
                nettingDetailNote = "Hóa đơn " + EmailService.money(edge.movedBillAmount) + "đ đã chuyển sang "
                        + String.join(", ", edge.movedBillPayerNames) + " trả thay";
            }
            if (nettingDetailNote == null && edge.cycleOffsetAmount > 0) {
                nettingDetailNote = "Đã cấn trừ nợ vòng: -" + EmailService.money(edge.cycleOffsetAmount) + "đ";
            }

            Map<String, Object> breakdownMap = new LinkedHashMap<>();
            breakdownMap.put("originalDebtSource", edge.originalDebtSource);
            breakdownMap.put("fullOffsetSources", edge.fullOffsetSources);
            breakdownMap.put("fullTransferOutSources", edge.fullTransferOutSources);
            breakdownMap.put("grossDebt", grossDebt);
            breakdownMap.put("nettedCredit", nettedCredit);
            breakdownMap.put("netAmount", netAmount);
            breakdownMap.put("formula", formula);
            breakdownMap.put("periodTitle", periodDebtTitle);
            breakdownMap.put("debtorName", debtor.getFullName());
            breakdownMap.put("creditorName", creditor.getFullName());
            breakdownMap.put("debtItems", debtItemsJson);
            breakdownMap.put("nettedItems", nettedItemsJson);

            // Multilateral netting metadata
            breakdownMap.put("directDebtAmount", edge.directDebtAmount);
            breakdownMap.put("transferredDebtAmount", edge.transferredDebtAmount);
            breakdownMap.put("offsetCreditAmount", edge.offsetCreditAmount);
            breakdownMap.put("cycleOffsetAmount", edge.cycleOffsetAmount);
            breakdownMap.put("offsetSources", edge.offsetSources);
            breakdownMap.put("transferSources", edge.transferSources);
            breakdownMap.put("nettingDetailNote", nettingDetailNote);
            // Tên hiển thị trên FE: người được nhận nợ thay, hoặc người đã trả thay.
            if (!transferredFrom.isEmpty() || !offsetBy.isEmpty()) {
                breakdownMap.put("transferredDebtorName", !transferredFrom.isEmpty() ? transferredFrom : offsetBy);
            }

            String breakdownJson = "{}";
            try {
                breakdownJson = objectMapper.writeValueAsString(breakdownMap);
            } catch (Exception e) {
                log.error("Lỗi serialize breakdownJson: {}", e.getMessage());
            }

            String identify = paymentRequestService.generateUniqueIdentify();
            String debtorBankName = paymentRequestService.resolveDebtorName(debtor);
            String note = PaymentDescriptionUtil.buildTransferDescriptionWithIdentify(identify, debtorBankName);

            List<TransactionSharingMember> allShares = new ArrayList<>();
            allShares.addAll(edge.debtShares);
            allShares.addAll(edge.nettedShares);
            allShares.addAll(edge.transferredShares);

            Transaction primaryTx = !edge.debtShares.isEmpty() ? edge.debtShares.get(0).getTransaction()
                    : (!allShares.isEmpty() ? allShares.get(0).getTransaction() : null);
            TransactionSharingMember primaryShare = !edge.debtShares.isEmpty() ? edge.debtShares.get(0)
                    : (!allShares.isEmpty() ? allShares.get(0) : null);

            PaymentRequest pr = PaymentRequest.builder()
                    .group(group)
                    .debtor(debtor)
                    .creditor(creditor)
                    .amount(netAmount)
                    .originalAmount(grossDebt)
                    .nettedAmount(nettedCredit)
                    .breakdownJson(breakdownJson)
                    .status(PaymentRequestStatus.PENDING)
                    .identify(identify)
                    .note(note)
                    .sharingMembers(allShares)
                    .transaction(primaryTx)
                    .sharingMember(primaryShare)
                    .build();

            edge.savedPr = paymentRequestRepository.save(pr);
            createdPaymentRequests++;
        }

        // Lưu kế hoạch giao dịch tạm lên yêu cầu thanh toán. Cạnh đã gộp vào cạnh khác được
        // thay bằng cạnh nhận; nếu hai bên đã gộp chung một yêu cầu thì không cần giao dịch tạm.
        for (PlannedInterim plan : plannedInterims) {
            BilateralDebtEdge owner = resolve(plan.owner());
            BilateralDebtEdge counterpart = resolve(plan.counterpart());
            if (owner == counterpart || counterpart.savedPr == null) continue;
            if (owner.settledNow) {
                // Phía owner đã "hoàn tất" ngay lúc chốt (vòng triệt tiêu hết): tạo giao dịch tạm luôn.
                paymentRequestService.createInterimAdjustment(group, counterpart.savedPr.getId(), plan.amount(),
                        plan.payer(), plan.debtor(), plan.title());
            } else if (owner.savedPr != null) {
                addInterimPlan(owner.savedPr, counterpart.savedPr, plan.amount(), plan.payer(), plan.debtor(), plan.title());
            }
        }

        // 2. Lấy tất cả PaymentRequest còn nợ trong nhóm (PENDING và WAITING_APPROVE)
        List<PaymentRequest> activeRequests = paymentRequestRepository.findByTransactionGroupIdAndStatusIn(
                group.getId(),
                List.of(PaymentRequestStatus.PENDING, PaymentRequestStatus.WAITING_APPROVE)
        );

        if (activeRequests.isEmpty()) {
            log.info("Nhóm {} không có khoản nợ nào trong kỳ {}.", group.getName(), periodNumber);
            return ManualSettlementResponse.builder()
                    .groupId(group.getId())
                    .groupName(group.getName())
                    .paymentRequestsCreated(createdPaymentRequests)
                    .paymentRequestsExisting(existingPaymentRequests)
                    .pendingRequests(0)
                    .waitingApproveRequests(0)
                    .statementQueued(false)
                    .build();
        }

        // 4. Tạo Snapshot JSON lưu trữ bất biến lịch sử kỳ sao kê
        List<Map<String, Object>> snapshotItems = new ArrayList<>();
        long totalPendingAmount = 0L;

        for (PaymentRequest pr : activeRequests) {
            if (pr.getStatus() == PaymentRequestStatus.PENDING) {
                totalPendingAmount += pr.getAmount();
            }
            User creditor = pr.getCreditor();
            PaymentInfo paymentInfo = paymentInfoRepository.findByUserId(creditor.getId()).orElse(null);

            PaymentRequestBreakdownResponse br = paymentRequestService.parseBreakdownJson(pr.getBreakdownJson());
            String txTitle = br != null && br.getPeriodTitle() != null && !br.getPeriodTitle().isBlank()
                    ? br.getPeriodTitle()
                    : periodDebtTitle;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("requestId", pr.getId().toString());
            item.put("transactionTitle", txTitle);
            item.put("periodTitle", txTitle);
            item.put("debtorId", pr.getDebtor().getId().toString());
            item.put("debtorName", pr.getDebtor().getFullName());
            item.put("creditorId", creditor.getId().toString());
            item.put("creditorName", creditor.getFullName());
            item.put("amount", pr.getAmount());
            item.put("originalAmount", pr.getOriginalAmount());
            item.put("nettedAmount", pr.getNettedAmount());
            item.put("breakdown", pr.getBreakdownJson());
            item.put("status", pr.getStatus().name());
            item.put("identify", pr.getIdentify());
            item.put("bankCode", paymentInfo != null ? paymentInfo.getBankCode() : null);
            item.put("bankName", paymentInfo != null ? paymentInfo.getBankName() : null);
            item.put("accountNumber", paymentInfo != null ? paymentInfo.getAccountNumber() : null);
            item.put("accountHolderName", paymentInfo != null ? paymentInfo.getAccountHolderName() : null);
            item.put("description", pr.getNote() != null ? pr.getNote() : PaymentDescriptionUtil.buildPaymentDescription(pr.getDebtor().getFullName()));
            snapshotItems.add(item);
        }

        String snapshotJson;
        try {
            Map<String, Object> snapshotMap = new LinkedHashMap<>();
            snapshotMap.put("groupId", group.getId().toString());
            snapshotMap.put("groupName", group.getName());
            snapshotMap.put("periodNumber", periodNumber);
            snapshotMap.put("startDate", startDate.toString());
            snapshotMap.put("endDate", endDate.toString());
            snapshotMap.put("totalPendingAmount", totalPendingAmount);
            snapshotMap.put("items", snapshotItems);
            snapshotJson = objectMapper.writeValueAsString(snapshotMap);
        } catch (Exception e) {
            log.error("Lỗi serialize snapshot sao kê nhóm {}: {}", group.getId(), e.getMessage());
            snapshotJson = "{}";
        }

        StatementPeriod period = StatementPeriod.builder()
                .group(group)
                .periodNumber(periodNumber)
                .startDate(startDate)
                .endDate(endDate)
                .snapshotJson(snapshotJson)
                .processedAt(LocalDateTime.now())
                .status("PROCESSED")
                .build();
        statementPeriodRepository.save(period);
        log.info("Đã tạo StatementPeriod kỳ {} cho nhóm {}", periodNumber, group.getName());

        // 5. Gom nợ theo từng Debtor và gửi Email Outbox
        Map<User, List<PaymentRequest>> debtorMap = new LinkedHashMap<>();
        for (PaymentRequest pr : activeRequests) {
            debtorMap.computeIfAbsent(pr.getDebtor(), k -> new ArrayList<>()).add(pr);
        }

        String periodTitle = "Kỳ " + periodNumber + " (" + startDate.format(DATE_FORMATTER) + " - " + endDate.format(DATE_FORMATTER) + ")";
        String statementWebUrl = emailService.getDashboardUrl() + "/groups/" + group.getId() + "/statements";

        for (Map.Entry<User, List<PaymentRequest>> entry : debtorMap.entrySet()) {
            User debtor = entry.getKey();
            List<PaymentRequest> requests = entry.getValue();

            long totalPendingDebt = requests.stream()
                    .filter(r -> r.getStatus() == PaymentRequestStatus.PENDING)
                    .mapToLong(PaymentRequest::getAmount)
                    .sum();

            StringBuilder pendingRowsHtml = new StringBuilder();
            StringBuilder waitingRowsHtml = new StringBuilder();
            boolean hasWaiting = false;

            for (PaymentRequest pr : requests) {
                User creditor = pr.getCreditor();
                PaymentInfo paymentInfo = paymentInfoRepository.findByUserId(creditor.getId()).orElse(null);
                String debtorBankName = paymentRequestService.resolveDebtorName(debtor);
                if (pr.getIdentify() == null || pr.getIdentify().isBlank()) {
                    String identify = paymentRequestService.generateUniqueIdentify();
                    pr.setIdentify(identify);
                    pr.setNote(PaymentDescriptionUtil.buildTransferDescriptionWithIdentify(identify, debtorBankName));
                    pr = paymentRequestRepository.save(pr);
                } else if (pr.getStatus() == PaymentRequestStatus.PENDING) {
                    String expectedNote = PaymentDescriptionUtil.buildTransferDescriptionWithIdentify(pr.getIdentify(), debtorBankName);
                    if (!expectedNote.equalsIgnoreCase(pr.getNote())) {
                        pr.setNote(expectedNote);
                        pr = paymentRequestRepository.save(pr);
                    }
                }
                String cleanDesc = pr.getNote();
                String actionUrl = emailService.getDashboardUrl() + "/payment-requests/" + pr.getId();
                PaymentRequestBreakdownResponse br = paymentRequestService.parseBreakdownJson(pr.getBreakdownJson());
                String itemTitle = br != null && br.getPeriodTitle() != null && !br.getPeriodTitle().isBlank()
                        ? br.getPeriodTitle()
                        : periodDebtTitle;

                if (pr.getStatus() == PaymentRequestStatus.PENDING) {
                    String qrImgHtml = "";
                    String bankInfoText = "";

                    if (paymentInfo != null) {
                        String qrUrl = paymentInfo.buildQrUrl(pr.getAmount(), cleanDesc);
                        qrImgHtml = "<div class=\"qr-container\" style=\"text-align:center;background:#f8fafc;padding:16px;margin:16px 0;\"><img src=\"" + qrUrl + "\" alt=\"Mã VietQR\" class=\"qr-img\" style=\"width:200px;max-width:100%;height:auto;display:block;margin:0 auto;\" /><div class=\"qr-desc\" style=\"font-size:12px;color:#475569;overflow-wrap:anywhere;margin-top:8px;\">STK: " + paymentInfo.getAccountNumber() + " (" + paymentInfo.getBankCode() + ") • " + paymentInfo.getAccountHolderName() + "<br/>Nội dung: <strong>" + cleanDesc + "</strong></div></div>";
                    } else {
                        bankInfoText = "<p style=\"font-size: 13px; color: #d97706; margin: 6px 0;\">Chủ nợ (" + creditor.getFullName() + ") chưa thiết lập STK ngân hàng. Vui lòng liên hệ trực tiếp.</p>";
                    }

                    StringBuilder breakdownHtml = new StringBuilder();
                    if (br != null && br.getNettedCredit() > 0) {
                        breakdownHtml.append("<div style=\"background: #f8fafc; border: 1px dashed #cbd5e1; border-radius: 6px; padding: 8px 12px; margin: 8px 0; font-size: 12px; color: #334155;\">")
                                .append("<div style=\"font-weight: 600; color: #0284c7; margin-bottom: 4px;\">✨ Đã cấn trừ nợ chéo 2 chiều:</div>")
                                .append("<div>• Tổng nợ gốc: <strong>").append(EmailService.money(br.getGrossDebt())).append(" VND</strong></div>")
                                .append("<div>• Khấu trừ nợ ngược lại: <strong style=\"color: #16a34a;\">-").append(EmailService.money(br.getNettedCredit())).append(" VND</strong></div>")
                                .append("<div style=\"margin-top: 4px; font-weight: 600;\">👉 Thực chuyển: ").append(EmailService.money(br.getNetAmount())).append(" VND</div>")
                                .append("<div style=\"font-size: 11px; color: #64748b; margin-top: 2px;\">Công thức: ").append(EmailService.escape(br.getFormula())).append("</div>")
                                .append("</div>");
                    }

                    pendingRowsHtml.append("<div class=\"item-card\" style=\"border:1px solid #e2e8f0;border-radius:10px;padding:20px;margin:16px 0;\">")
                            .append("<div class=\"item-header\" style=\"margin-bottom:12px;\">")
                            .append("<span class=\"item-title\" style=\"display:block;font-size:15px;font-weight:bold;color:#0f172a;\">").append(EmailService.escape(itemTitle)).append("</span>")
                            .append("<span class=\"item-amount\" style=\"display:block;font-size:22px;color:#be123c;font-weight:bold;margin:8px 0;\">").append(EmailService.money(pr.getAmount())).append(" VND</span>")
                            .append("</div>")
                            .append("<div class=\"item-creditor\" style=\"font-size:13px;color:#475569;margin-bottom:12px;\">Người nhận: <strong>").append(EmailService.escape(creditor.getFullName())).append("</strong></div>")
                            .append(breakdownHtml)
                            .append(bankInfoText)
                            .append(qrImgHtml)
                            .append("<div style=\"text-align: center; margin-top: 10px;\"><a href=\"").append(actionUrl).append("\" class=\"btn-action\" style=\"display:inline-block;background:#4f46e5;border:12px solid #4f46e5;border-left-width:20px;border-right-width:20px;border-radius:8px;color:#ffffff;text-decoration:none;font-size:14px;font-weight:bold;text-align:center;\" target=\"_blank\">Xem yêu cầu thanh toán</a></div>")
                            .append("</div>");

                } else if (pr.getStatus() == PaymentRequestStatus.WAITING_APPROVE) {
                    hasWaiting = true;
                    waitingRowsHtml.append("<div class=\"waiting-card\" style=\"background:#fffbeb;border:1px solid #fde68a;padding:16px;margin:12px 0;border-radius:8px;\">")
                            .append("<strong>").append(EmailService.escape(itemTitle)).append("</strong>: ")
                            .append(EmailService.money(pr.getAmount())).append(" VND (Người nhận: ").append(EmailService.escape(creditor.getFullName())).append(")<br/>")
                            .append("<span style=\"font-size: 12px; color: #0284c7;\">⏳ Đang chờ chủ nợ xác nhận nhận tiền - Không cần chuyển lại</span>")
                            .append("</div>");
                }
            }

            String waitingSectionHtml = "";
            if (hasWaiting) {
                waitingSectionHtml = "<div class=\"section-title\" style=\"font-size:18px;font-weight:bold;color:#0f172a;margin:28px 0 14px;\">⏳ Các Khoản Đang Chờ Duyệt</div>"
                        + "<p style=\"font-size: 13px; color: #64748b; margin-top: -4px;\">Các khoản này bạn đã xác nhận thanh toán. Vui lòng không chuyển lại:</p>"
                        + waitingRowsHtml.toString();
            }

            String finalPendingHtml = pendingRowsHtml.length() > 0 ? pendingRowsHtml.toString() : "<p style=\"color: #64748b;\">Bạn không có khoản nợ nào cần chuyển tiền trong kỳ này.</p>";
            String emailHtml = emailService.buildStatementHtml(
                    debtor.getFullName(),
                    group.getName(),
                    periodTitle,
                    totalPendingDebt,
                    finalPendingHtml,
                    waitingSectionHtml,
                    statementWebUrl
            );

            String businessKey = "STATEMENT:" + group.getId() + ":" + debtor.getId() + ":" + periodNumber;
            String subject = "Sao kê chi tiêu nhóm " + group.getName() + " - " + periodTitle;

            if (!SUPPRESS_EMAILS.get() && group.allowsEmail(EmailType.STATEMENT)) emailOutboxService.recordOutbox(
                    EmailType.STATEMENT,
                    debtor.getEmail(),
                    debtor.getFullName(),
                    subject,
                    emailHtml,
                    snapshotJson,
                    businessKey,
                    endDate.toLocalDate()
            );
        }

        // 6. Gom khoản nhận theo từng Creditor và gửi Email Outbox
        Map<User, List<PaymentRequest>> creditorMap = new LinkedHashMap<>();
        for (PaymentRequest pr : activeRequests) {
            creditorMap.computeIfAbsent(pr.getCreditor(), k -> new ArrayList<>()).add(pr);
        }

        for (Map.Entry<User, List<PaymentRequest>> entry : creditorMap.entrySet()) {
            User creditor = entry.getKey();
            List<PaymentRequest> requests = entry.getValue();

            long totalToReceive = requests.stream()
                    .mapToLong(PaymentRequest::getAmount)
                    .sum();

            StringBuilder incomingRowsHtml = new StringBuilder();
            for (PaymentRequest pr : requests) {
                User debtor = pr.getDebtor();
                PaymentRequestBreakdownResponse br = paymentRequestService.parseBreakdownJson(pr.getBreakdownJson());
                String itemTitle = br != null && br.getPeriodTitle() != null && !br.getPeriodTitle().isBlank()
                        ? br.getPeriodTitle()
                        : periodDebtTitle;

                String statusBadge = pr.getStatus() == PaymentRequestStatus.WAITING_APPROVE
                        ? "<span style=\"display:inline-block;font-size:11px;font-weight:600;padding:2px 8px;border-radius:9999px;background:#fef3c7;color:#92400e;margin-left:6px;border:1px solid #fde68a;\">Chờ bạn duyệt</span>"
                        : "<span style=\"display:inline-block;font-size:11px;font-weight:600;padding:2px 8px;border-radius:9999px;background:#f1f5f9;color:#475569;margin-left:6px;border:1px solid #cbd5e1;\">Đang chờ chuyển</span>";

                StringBuilder nettingNoteHtml = new StringBuilder();
                if (br != null && br.getNettingDetailNote() != null && !br.getNettingDetailNote().isBlank()) {
                    nettingNoteHtml.append("<div style=\"background:#f8fafc;border:1px dashed #cbd5e1;border-radius:6px;padding:8px 12px;margin:8px 0;font-size:12px;color:#334155;\">")
                            .append("<div style=\"font-weight:600;color:#0284c7;margin-bottom:2px;\">✨ Ghi chú cấn trừ:</div>")
                            .append("<div>").append(EmailService.escape(br.getNettingDetailNote())).append("</div>")
                            .append("</div>");
                } else if (br != null && br.getNettedCredit() > 0) {
                    nettingNoteHtml.append("<div style=\"background:#f8fafc;border:1px dashed #cbd5e1;border-radius:6px;padding:8px 12px;margin:8px 0;font-size:12px;color:#334155;\">")
                            .append("<div style=\"font-weight:600;color:#0284c7;margin-bottom:2px;\">✨ Cấn trừ nợ chéo 2 chiều:</div>")
                            .append("<div>Khấu trừ ngược lại: <strong style=\"color:#16a34a;\">-").append(EmailService.money(br.getNettedCredit())).append(" VND</strong></div>")
                            .append("<div style=\"font-size:11px;color:#64748b;\">Công thức: ").append(EmailService.escape(br.getFormula())).append("</div>")
                            .append("</div>");
                }

                String actionUrl = emailService.getDashboardUrl() + "/payment-requests/" + pr.getId();

                incomingRowsHtml.append("<div class=\"item-card\" style=\"border:1px solid #e2e8f0;border-radius:10px;padding:20px;margin:16px 0;background:#ffffff;\">")
                        .append("<table role=\"presentation\" width=\"100%\" cellspacing=\"0\" cellpadding=\"0\" style=\"margin-bottom:8px;\">")
                        .append("<tr>")
                        .append("<td align=\"left\" style=\"vertical-align:middle;\">")
                        .append("<span style=\"font-size:15px;font-weight:bold;color:#0f172a;\">").append(EmailService.escape(debtor.getFullName())).append("</span>")
                        .append(statusBadge)
                        .append("</td>")
                        .append("<td align=\"right\" style=\"vertical-align:top;\">")
                        .append("<span style=\"font-size:20px;font-weight:bold;color:#047857;\">+").append(EmailService.money(pr.getAmount())).append(" VND</span>")
                        .append("</td>")
                        .append("</tr>")
                        .append("</table>")
                        .append("<div style=\"font-size:13px;color:#64748b;margin-bottom:6px;\">Khoản: <strong>").append(EmailService.escape(itemTitle)).append("</strong></div>");

                if (pr.getNote() != null && !pr.getNote().isBlank()) {
                    incomingRowsHtml.append("<div style=\"font-size:12px;color:#475569;background:#f8fafc;padding:6px 10px;border-radius:6px;margin:6px 0;\">Nội dung CK dự kiến: <strong>").append(EmailService.escape(pr.getNote())).append("</strong></div>");
                }

                incomingRowsHtml.append(nettingNoteHtml)
                        .append("<div style=\"text-align:right;margin-top:10px;\"><a href=\"").append(actionUrl).append("\" style=\"font-size:13px;color:#4f46e5;text-decoration:none;font-weight:600;\">Xem chi tiết khoản thanh toán &rarr;</a></div>")
                        .append("</div>");
            }

            String finalIncomingHtml = incomingRowsHtml.length() > 0 ? incomingRowsHtml.toString() : "<p style=\"color:#64748b;\">Không có khoản thanh toán nào đang chờ bạn nhận.</p>";
            String emailHtml = emailService.buildCreditorStatementHtml(
                    creditor.getFullName(),
                    group.getName(),
                    periodTitle,
                    totalToReceive,
                    finalIncomingHtml,
                    statementWebUrl
            );

            String businessKey = "STATEMENT_CREDIT:" + group.getId() + ":" + creditor.getId() + ":" + periodNumber;
            String subject = "Thông báo nhận tiền sao kê nhóm " + group.getName() + " - " + periodTitle;

            if (!SUPPRESS_EMAILS.get() && group.allowsEmail(EmailType.STATEMENT)) emailOutboxService.recordOutbox(
                    EmailType.STATEMENT,
                    creditor.getEmail(),
                    creditor.getFullName(),
                    subject,
                    emailHtml,
                    snapshotJson,
                    businessKey,
                    endDate.toLocalDate()
            );
        }

        long pendingCount = activeRequests.stream().filter(r -> r.getStatus() == PaymentRequestStatus.PENDING).count();
        long waitingCount = activeRequests.stream().filter(r -> r.getStatus() == PaymentRequestStatus.WAITING_APPROVE).count();
        return ManualSettlementResponse.builder()
                .groupId(group.getId())
                .groupName(group.getName())
                .paymentRequestsCreated(createdPaymentRequests)
                .paymentRequestsExisting(existingPaymentRequests)
                .pendingRequests((int) pendingCount)
                .waitingApproveRequests((int) waitingCount)
                .statementQueued(true)
                .build();
    }

    /**
     * Chuyển k từ A→B và B→C sang A→C. Cạnh về 0 được gộp vào A→C; cạnh còn dư chuyển các bill
     * khớp nguyên vẹn sang A→C và lập kế hoạch giao dịch tạm cho phần lẻ. Trả về cạnh A→C.
     */
    private BilateralDebtEdge transferDebt(List<BilateralDebtEdge> debtEdges, List<PlannedInterim> plannedInterims,
                                           BilateralDebtEdge edgeAB, BilateralDebtEdge edgeBC, long k) {
        User userA = edgeAB.debtor;
        User userB = edgeAB.creditor;
        User userC = edgeBC.creditor;
        BilateralDebtEdge edgeAC = findEdge(debtEdges, userA, userC);
        if (edgeAC == null) {
            edgeAC = new BilateralDebtEdge();
            edgeAC.debtor = userA;
            edgeAC.creditor = userC;
            debtEdges.add(edgeAC);
        }

        // Chụp hóa đơn hai cạnh trước khi chuyển bill/gộp share, để giải trình dòng "trả thay".
        Map<String, Object> bcSource = thirdPartySource(edgeBC, k);
        // Snapshot này giữ nguyên amount=k; offsetSources bên dưới dùng bản sao cho phần lẻ.
        Map<String, Object> abSourceForAc = thirdPartySource(edgeAB, k);
        bcSource.put("debtorSource", abSourceForAc);
        edgeAC.transferSources.add(bcSource);
        edgeBC.fullOffsetSources.add(new LinkedHashMap<>(abSourceForAc));
        edgeAB.fullTransferOutSources.add(new LinkedHashMap<>(bcSource));

        edgeAB.netAmount -= k;
        edgeBC.netAmount -= k;
        edgeAC.netAmount += k;
        edgeAC.transferredDebtAmount += k;
        edgeAC.transferredFromNames.add(userB.getFullName());

        if (edgeAB.netAmount == 0L) {
            absorbShares(edgeAB, edgeAC);
        } else {
            // A–B chuyển một phần: A vẫn còn nợ B, yêu cầu A→B giữ các bill còn lại.
            long remainder = k - moveBills(edgeAB, edgeAC, k);
            edgeAB.transferOutAmount += k;
            edgeAB.transferOutRemainder += remainder;
            edgeAB.transferOutCreditor = userC;
            if (remainder > 0) {
                // A trả C trước: bill A–B còn UNPAID đủ nhưng A đã trả thay phần lẻ → "B nợ A".
                plannedInterims.add(new PlannedInterim(edgeAC, edgeAB, remainder, userA, userB,
                        "[Cấn trừ sao kê] " + userA.getFullName() + " đã trả " + userC.getFullName()
                                + " thay " + userB.getFullName() + " (chờ " + userA.getFullName()
                                + " trả " + userB.getFullName() + ")"));
                // A trả B trước: bill A–B đã PAID đủ nhưng A còn phải trả C phần lẻ → "A nợ B".
                plannedInterims.add(new PlannedInterim(edgeAB, edgeAC, remainder, userB, userA,
                        "[Cấn trừ sao kê] " + userA.getFullName() + " còn trả " + userC.getFullName()
                                + " thay " + userB.getFullName() + " (chờ " + userA.getFullName()
                                + " trả " + userC.getFullName() + ")"));
            }
        }
        if (edgeBC.netAmount == 0L) {
            absorbShares(edgeBC, edgeAC);
        } else {
            // B–C còn dư: B vẫn còn trả C phần còn lại qua yêu cầu B→C.
            long remainder = k - moveBills(edgeBC, edgeAC, k);
            edgeBC.offsetCreditAmount += remainder;
            if (remainder > 0) {
                edgeBC.offsetByNames.add(userA.getFullName());
                Map<String, Object> abSource = new LinkedHashMap<>(abSourceForAc);
                abSource.put("amount", remainder);
                edgeBC.offsetSources.add(abSource);
                // A trả C trước: bill B–C còn UNPAID đủ nhưng A đã trả thay phần lẻ → "C nợ B".
                plannedInterims.add(new PlannedInterim(edgeAC, edgeBC, remainder, userB, userC,
                        "[Cấn trừ sao kê] " + userA.getFullName() + " đã trả " + userC.getFullName()
                                + " thay " + userB.getFullName() + " (chờ " + userB.getFullName()
                                + " trả " + userC.getFullName() + ")"));
                // B trả C trước: bill B–C đã PAID đủ nhưng phần lẻ còn chờ A trả C → "B nợ C".
                plannedInterims.add(new PlannedInterim(edgeBC, edgeAC, remainder, userC, userB,
                        "[Cấn trừ sao kê] " + userC.getFullName() + " tạm ứng phần "
                                + userA.getFullName() + " trả thay " + userB.getFullName()
                                + " (chờ " + userA.getFullName() + " trả " + userC.getFullName() + ")"));
            }
        }
        log.info("Cấn trừ đa phương: {} nợ {} {}đ chuyển sang trả {}", userA.getFullName(), userB.getFullName(),
                k, userC.getFullName());
        return edgeAC;
    }

    /**
     * Tìm một vòng A→B→C→A và triệt tiêu t = min của vòng: chuyển A→B, B→C thành A→C (có kế hoạch
     * giao dịch tạm như chuyển nợ thường), rồi cấn trừ A→C với C→A. Trả về false nếu không còn vòng.
     */
    private boolean cancelOneCycle(List<BilateralDebtEdge> debtEdges, List<PlannedInterim> plannedInterims, Group group) {
        for (BilateralDebtEdge e1 : debtEdges) {
            if (e1.netAmount <= 0) continue;
            for (BilateralDebtEdge e2 : debtEdges) {
                if (e2.netAmount <= 0 || !sameUser(e2.debtor, e1.creditor)) continue;
                if (sameUser(e2.creditor, e1.debtor)) continue;
                BilateralDebtEdge e3 = findEdge(debtEdges, e2.creditor, e1.debtor);
                if (e3 == null || e3.netAmount <= 0) continue;

                long t = Math.min(e1.netAmount, Math.min(e2.netAmount, e3.netAmount));
                BilateralDebtEdge edgeAC = transferDebt(debtEdges, plannedInterims, e1, e2, t);
                // A→C (= t) cấn trừ với C→A: A→C về 0.
                edgeAC.netAmount -= t;
                e3.netAmount -= t;
                e3.cycleOffsetAmount += t;
                if (e3.netAmount > 0) {
                    absorbShares(edgeAC, e3);
                } else {
                    BilateralDebtEdge survivor = e1.netAmount > 0 ? e1 : (e2.netAmount > 0 ? e2 : null);
                    if (survivor != null) {
                        absorbShares(edgeAC, survivor);
                        absorbShares(e3, survivor);
                    } else {
                        // Vòng triệt tiêu hoàn toàn: giống cấn trừ 2 chiều bằng nhau.
                        LocalDateTime now = LocalDateTime.now();
                        for (BilateralDebtEdge e : List.of(edgeAC, e3)) {
                            for (TransactionSharingMember sm : edgeShares(e)) {
                                sm.setIsPaid(true);
                                sm.setPaidAt(now);
                                sharingMemberRepository.save(sm);
                            }
                            clearShares(e);
                            e.settledNow = true;
                        }
                    }
                }
                log.info("Triệt tiêu nợ vòng {}đ giữa {}, {} và {} trong nhóm {}", t,
                        e1.debtor.getFullName(), e2.debtor.getFullName(), e3.debtor.getFullName(), group.getName());
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private void addInterimPlan(PaymentRequest owner, PaymentRequest counterpart, long amount,
                                User payer, User debtor, String title) {
        try {
            Map<String, Object> map = objectMapper.readValue(owner.getBreakdownJson(), Map.class);
            List<Map<String, Object>> plans = (List<Map<String, Object>>) map.computeIfAbsent(
                    "interimPlans", key -> new ArrayList<Map<String, Object>>());
            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("counterpartPaymentRequestId", counterpart.getId().toString());
            plan.put("amount", amount);
            plan.put("payerId", payer.getId().toString());
            plan.put("debtorId", debtor.getId().toString());
            plan.put("title", title);
            plans.add(plan);
            owner.setBreakdownJson(objectMapper.writeValueAsString(map));
            paymentRequestRepository.save(owner);
        } catch (Exception ex) {
            log.error("Lỗi lưu kế hoạch giao dịch tạm cho request {}: {}", owner.getId(), ex.getMessage());
        }
    }

    /**
     * Chạy vào 08:30 AM hàng ngày:
     * 1. Gom toàn bộ khoản nợ PENDING của 1 người trên TẤT CẢ CÁC NHÓM vào duy nhất 01 email.
     * 2. Mỗi khoản nợ hiển thị đúng mã VietQR riêng, số tiền riêng, tên hóa đơn, tên nhóm.
     * 3. Lưu paymentRequestIds vào payloadJson để phục vụ Just-In-Time check khi gửi.
     */
    @Scheduled(cron = "0 30 8 * * ?", zone = "Asia/Ho_Chi_Minh")
    @Transactional(readOnly = true)
    public void sendDailyPendingReminders() {
        LocalDate todayDate = LocalDate.now(businessClock);
        log.info("Bắt đầu tiến trình 08:30 sáng nhắc nhở các yêu cầu thanh toán PENDING ngày {}...", todayDate);

        List<PaymentRequest> pendingRequests = paymentRequestRepository.findByStatus(PaymentRequestStatus.PENDING);
        if (pendingRequests.isEmpty()) {
            log.info("Không có yêu cầu thanh toán PENDING nào cần nhắc nợ.");
            return;
        }

        // Gom toàn bộ nợ theo Debtor
        Map<User, List<PaymentRequest>> debtorMap = new LinkedHashMap<>();
        for (PaymentRequest pr : pendingRequests) {
            Group emailGroup = pr.getGroup() != null ? pr.getGroup() : (pr.getTransaction() != null ? pr.getTransaction().getGroup() : null);
            if (emailGroup != null && !emailGroup.allowsEmail(EmailType.DEBT_REMINDER)) continue;
            debtorMap.computeIfAbsent(pr.getDebtor(), k -> new ArrayList<>()).add(pr);
        }

        for (Map.Entry<User, List<PaymentRequest>> entry : debtorMap.entrySet()) {
            User debtor = entry.getKey();
            List<PaymentRequest> requests = entry.getValue();

            long totalDebt = requests.stream().mapToLong(PaymentRequest::getAmount).sum();
            StringBuilder debtRowsHtml = new StringBuilder();
            List<String> requestIds = new ArrayList<>();

            for (PaymentRequest pr : requests) {
                requestIds.add(pr.getId().toString());
                User creditor = pr.getCreditor();
                PaymentRequestBreakdownResponse br = paymentRequestService.parseBreakdownJson(pr.getBreakdownJson());
                String groupName = pr.getGroup() != null ? pr.getGroup().getName() : (pr.getTransaction() != null ? pr.getTransaction().getGroup().getName() : "Nhóm");
                String itemTitle = br != null && br.getPeriodTitle() != null && !br.getPeriodTitle().isBlank()
                        ? br.getPeriodTitle()
                        : (pr.getTransaction() != null ? pr.getTransaction().getTitle() : null);
                if (itemTitle == null && br != null && br.getDebtItems() != null && !br.getDebtItems().isEmpty()) {
                    itemTitle = br.getDebtItems().stream()
                            .map(PaymentRequestItemResponse::getTransactionTitle)
                            .collect(Collectors.joining(", "));
                }
                if (itemTitle == null) {
                    itemTitle = "Tất toán nợ nhóm " + groupName;
                }

                PaymentInfo paymentInfo = paymentInfoRepository.findByUserId(creditor.getId()).orElse(null);
                String cleanDesc = pr.getNote() != null && !pr.getNote().isBlank()
                        ? pr.getNote()
                        : PaymentDescriptionUtil.buildTransferDescriptionWithIdentify(pr.getIdentify(), paymentRequestService.resolveDebtorName(debtor));
                String actionUrl = emailService.getDashboardUrl() + "/payment-requests/" + pr.getId();

                String qrImgHtml = "";
                String bankInfoText = "";

                if (paymentInfo != null) {
                    String qrUrl = paymentInfo.buildQrUrl(pr.getAmount(), cleanDesc);
                    qrImgHtml = "<div class=\"qr-container\" style=\"text-align:center;background:#f8fafc;padding:16px;margin:16px 0;\"><img src=\"" + qrUrl + "\" alt=\"Mã VietQR\" class=\"qr-img\" style=\"width:200px;max-width:100%;height:auto;display:block;margin:0 auto;\" /><div class=\"qr-desc\" style=\"font-size:12px;color:#475569;overflow-wrap:anywhere;margin-top:8px;\">STK: " + paymentInfo.getAccountNumber() + " (" + paymentInfo.getBankCode() + ") • " + paymentInfo.getAccountHolderName() + "<br/>Nội dung: <strong>" + cleanDesc + "</strong></div></div>";
                } else {
                    bankInfoText = "<p style=\"font-size: 13px; color: #d97706; margin: 6px 0;\">Chủ nợ (" + creditor.getFullName() + ") chưa thiết lập STK ngân hàng.</p>";
                }

                StringBuilder breakdownHtml = new StringBuilder();
                if (br != null && br.getNettedCredit() > 0) {
                    breakdownHtml.append("<div style=\"background: #f8fafc; border: 1px dashed #cbd5e1; border-radius: 6px; padding: 8px 12px; margin: 8px 0; font-size: 12px; color: #334155;\">")
                            .append("<div style=\"font-weight: 600; color: #0284c7; margin-bottom: 4px;\">✨ Đã cấn trừ nợ chéo 2 chiều:</div>")
                            .append("<div>• Tổng nợ gốc: <strong>").append(EmailService.money(br.getGrossDebt())).append(" VND</strong></div>")
                            .append("<div>• Khấu trừ nợ ngược lại: <strong style=\"color: #16a34a;\">-").append(EmailService.money(br.getNettedCredit())).append(" VND</strong></div>")
                            .append("<div style=\"margin-top: 4px; font-weight: 600;\">👉 Thực chuyển: ").append(EmailService.money(br.getNetAmount())).append(" VND</div>")
                            .append("<div style=\"font-size: 11px; color: #64748b; margin-top: 2px;\">Công thức: ").append(EmailService.escape(br.getFormula())).append("</div>")
                            .append("</div>");
                }

                debtRowsHtml.append("<div class=\"item-card\" style=\"border:1px solid #e2e8f0;border-radius:10px;padding:20px;margin:16px 0;\">")
                        .append("<div class=\"item-header\" style=\"margin-bottom:12px;\">")
                        .append("<span class=\"item-title\" style=\"display:block;font-size:15px;font-weight:bold;color:#0f172a;\">").append(EmailService.escape(itemTitle)).append(" (Nhóm: ").append(EmailService.escape(groupName)).append(")</span>")
                        .append("<span class=\"item-amount\" style=\"display:block;font-size:22px;color:#be123c;font-weight:bold;margin:8px 0;\">").append(EmailService.money(pr.getAmount())).append(" VND</span>")
                        .append("</div>")
                        .append("<div class=\"item-creditor\" style=\"font-size:13px;color:#475569;margin-bottom:12px;\">Người nhận: <strong>").append(EmailService.escape(creditor.getFullName())).append("</strong></div>")
                        .append(breakdownHtml)
                        .append(bankInfoText)
                        .append(qrImgHtml)
                        .append("<div style=\"text-align: center; margin-top: 10px;\"><a href=\"").append(actionUrl).append("\" class=\"btn-action\" style=\"display:inline-block;background:#4f46e5;border:12px solid #4f46e5;border-left-width:20px;border-right-width:20px;border-radius:8px;color:#ffffff;text-decoration:none;font-size:14px;font-weight:bold;text-align:center;\" target=\"_blank\">Xem yêu cầu thanh toán</a></div>")
                        .append("</div>");
            }

            String emailHtml = emailService.buildDebtReminderHtml(
                    debtor.getFullName(),
                    totalDebt,
                    requests.size(),
                    debtRowsHtml.toString()
            );

            String payloadJson;
            try {
                payloadJson = objectMapper.writeValueAsString(Map.of("paymentRequestIds", requestIds));
            } catch (Exception e) {
                payloadJson = "{}";
            }

            String businessKey = "DEBT_REMINDER:" + debtor.getId() + ":" + todayDate;
            String subject = "Nhắc nhở: Bạn có " + requests.size() + " khoản nợ cần thanh toán - Billing Sharing";

            emailOutboxService.recordOutbox(
                    EmailType.DEBT_REMINDER,
                    debtor.getEmail(),
                    debtor.getFullName(),
                    subject,
                    emailHtml,
                    payloadJson,
                    businessKey,
                    todayDate
            );
        }
    }

    /**
     * Chạy vào 4:00 AM ngày 5 hàng tháng:
     * Dọn dẹp tất cả các password reset token đã hết hạn hoặc đã sử dụng để tối ưu cơ sở dữ liệu.
     */
    @Scheduled(cron = "0 0 4 5 * ?", zone = "Asia/Ho_Chi_Minh")
    @Transactional
    public void cleanupExpiredAndUsedPasswordResetTokens() {
        log.info("Bắt đầu tiến trình 4:00 AM ngày 5 hàng tháng dọn dẹp các token đã hết hạn hoặc đã sử dụng...");
        try {
            LocalDateTime now = LocalDateTime.now();
            int deletedCount = tokenRepository.deleteExpiredOrUsedTokens(now);
            log.info("Đã xóa {} token đã hết hạn hoặc đã sử dụng thành công.", deletedCount);
        } catch (Exception e) {
            log.error("Lỗi khi dọn dẹp token: {}", e.getMessage(), e);
        }
    }
}
