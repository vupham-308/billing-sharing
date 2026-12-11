package com.kai.billingsharing.service;

import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Đối soát dữ liệu công nợ: phát hiện chỗ lệch giữa số dư lưu, bill UNPAID, yêu cầu thanh toán và
 * giao dịch tạm cấn trừ; cung cấp thao tác sửa có ghi nhật ký.
 */
@Service
@RequiredArgsConstructor
public class AdminReconciliationService {
    private static final Set<PaymentRequestStatus> ACTIVE =
            EnumSet.of(PaymentRequestStatus.PENDING, PaymentRequestStatus.WAITING_APPROVE);

    private final TransactionSharingMemberRepository shares;
    private final TransactionRepository transactions;
    private final PaymentRequestRepository requests;
    private final StatementPeriodRepository periods;
    private final GroupMemberRepository members;
    private final UserRepository users;
    private final AdminTransactionService transactionService;
    private final AdminAuditService audit;

    public record Report(LocalDateTime generatedAt, List<BalanceIssue> balanceIssues, List<ShareIssue> shareIssues,
                         List<InterimIssue> interimIssues, List<RequestIssue> requestIssues) {}

    /** groupId null: số dư tổng của user; có groupId: số dư thành viên trong nhóm. */
    public record BalanceIssue(UUID userId, String userName, String email, UUID groupId, String groupName,
                               long stored, long derived) {}

    /**
     * IN_COMPLETED_REQUEST: bill vẫn UNPAID dù thuộc yêu cầu đã hoàn tất (lỗi B–C bị bỏ sót).
     * MISSED_BY_STATEMENT: bill tạo trước kỳ sao kê gần nhất nhưng không thuộc yêu cầu nào đang chờ: kỳ tới sẽ đòi lại.
     * DUPLICATE_ACTIVE_REQUEST: bill nằm trong hơn một yêu cầu đang chờ.
     */
    public record ShareIssue(String type, UUID shareId, UUID transactionId, String title, UUID groupId,
                             String groupName, String debtorName, String payerName, long amount,
                             boolean isPaid, LocalDateTime createdAt, List<UUID> paymentRequestIds) {}

    /** RELATED_COMPLETED / RELATED_CANCELLED / RELATED_MISSING / NO_RELATED: giao dịch tạm không còn yêu cầu nào để tự xóa nó. */
    public record InterimIssue(String type, UUID transactionId, String title, String groupName, String payerName,
                               String debtorName, long amount, UUID relatedPaymentRequestId, LocalDateTime createdAt) {}

    /**
     * LEGACY_BREAKDOWN: yêu cầu đang chờ dùng breakdown của cơ chế cũ (không tạo giao dịch tạm khi hoàn tất).
     * PAID_SHARES_IN_ACTIVE: yêu cầu đang chờ nhưng có bill đã PAID: trả nữa sẽ thành trả hai lần.
     */
    public record RequestIssue(String type, UUID paymentRequestId, String groupName, String debtorName,
                               String creditorName, long amount, String status, LocalDateTime createdAt) {}

    public record BalanceChange(UUID userId, String userName, UUID groupId, String groupName, long before, long after) {}

    @Transactional(readOnly = true)
    public Report report() {
        List<TransactionSharingMember> outstanding = shares.findAllOutstanding();
        List<PaymentRequest> active = requests.findWithSharesByStatusIn(ACTIVE);

        // Bill → yêu cầu đang chờ (join table + share chính).
        Map<UUID, List<PaymentRequest>> activeByShare = new HashMap<>();
        for (PaymentRequest pr : active) {
            Set<UUID> seen = new HashSet<>();
            List<TransactionSharingMember> prShares = new ArrayList<>(pr.getSharingMembers());
            if (pr.getSharingMember() != null) prShares.add(pr.getSharingMember());
            for (TransactionSharingMember s : prShares) {
                if (s != null && seen.add(s.getId())) activeByShare.computeIfAbsent(s.getId(), k -> new ArrayList<>()).add(pr);
            }
        }

        Map<UUID, LocalDateTime> lastStatementEnd = new HashMap<>();
        for (StatementPeriod p : periods.findAll()) {
            if (p.getGroup() == null || p.getEndDate() == null) continue;
            lastStatementEnd.merge(p.getGroup().getId(), p.getEndDate(), (a, b) -> a.isAfter(b) ? a : b);
        }

        // Liên kết của các bill UNPAID không thuộc yêu cầu đang chờ: có nằm trong yêu cầu đã hoàn tất không?
        List<UUID> candidates = outstanding.stream()
                .filter(s -> !Boolean.TRUE.equals(s.getTransaction().getIsAdjustment()))
                .map(TransactionSharingMember::getId)
                .filter(id -> !activeByShare.containsKey(id))
                .toList();
        Map<UUID, List<AdminTransactionService.ShareLink>> links = transactionService.linksForShares(candidates);

        List<ShareIssue> shareIssues = new ArrayList<>();
        for (TransactionSharingMember s : outstanding) {
            Transaction tx = s.getTransaction();
            if (Boolean.TRUE.equals(tx.getIsAdjustment()) || activeByShare.containsKey(s.getId())) continue;
            List<UUID> completed = links.getOrDefault(s.getId(), List.of()).stream()
                    .filter(l -> l.status() == PaymentRequestStatus.COMPLETED)
                    .map(AdminTransactionService.ShareLink::paymentRequestId).toList();
            if (!completed.isEmpty()) {
                shareIssues.add(shareIssue("IN_COMPLETED_REQUEST", s, completed));
                continue;
            }
            LocalDateTime end = lastStatementEnd.get(tx.getGroup().getId());
            if (end != null && tx.getCreatedAt() != null && tx.getCreatedAt().isBefore(end)) {
                shareIssues.add(shareIssue("MISSED_BY_STATEMENT", s, List.of()));
            }
        }
        for (var entry : activeByShare.entrySet()) {
            if (entry.getValue().size() < 2) continue;
            TransactionSharingMember s = shares.findById(entry.getKey()).orElse(null);
            if (s != null) shareIssues.add(shareIssue("DUPLICATE_ACTIVE_REQUEST", s,
                    entry.getValue().stream().map(PaymentRequest::getId).toList()));
        }

        List<RequestIssue> requestIssues = new ArrayList<>();
        for (PaymentRequest pr : active) {
            String json = pr.getBreakdownJson();
            if (json != null && (json.contains("\"transferredDebtorId\"") || json.contains("\"linkedPaymentRequestId\""))) {
                requestIssues.add(requestIssue("LEGACY_BREAKDOWN", pr));
            }
            boolean anyPaid = pr.getSharingMembers().stream().anyMatch(s -> Boolean.TRUE.equals(s.getIsPaid()))
                    || (pr.getSharingMember() != null && Boolean.TRUE.equals(pr.getSharingMember().getIsPaid()));
            if (anyPaid) requestIssues.add(requestIssue("PAID_SHARES_IN_ACTIVE", pr));
        }

        List<InterimIssue> interimIssues = new ArrayList<>();
        Map<UUID, Optional<PaymentRequest>> prCache = new HashMap<>();
        for (Transaction tx : transactions.findByIsAdjustmentTrue()) {
            List<TransactionSharingMember> unpaid = shares.findByTransactionId(tx.getId()).stream()
                    .filter(s -> !Boolean.TRUE.equals(s.getIsPaid()) && !s.getUser().getId().equals(tx.getPayer().getId()))
                    .toList();
            if (unpaid.isEmpty()) continue;
            String type;
            if (tx.getRelatedPaymentRequestId() == null) {
                type = "NO_RELATED";
            } else {
                Optional<PaymentRequest> related = prCache.computeIfAbsent(tx.getRelatedPaymentRequestId(), requests::findById);
                if (related.isEmpty()) type = "RELATED_MISSING";
                else if (related.get().getStatus() == PaymentRequestStatus.COMPLETED) type = "RELATED_COMPLETED";
                else if (related.get().getStatus() == PaymentRequestStatus.CANCELLED) type = "RELATED_CANCELLED";
                else continue; // Bình thường: đang chờ yêu cầu liên quan hoàn tất.
            }
            for (TransactionSharingMember s : unpaid) {
                interimIssues.add(new InterimIssue(type, tx.getId(), tx.getTitle(),
                        tx.getGroup() != null ? tx.getGroup().getName() : null, tx.getPayer().getFullName(),
                        s.getUser().getFullName(), s.getShareAmount(), tx.getRelatedPaymentRequestId(), tx.getCreatedAt()));
            }
        }

        return new Report(LocalDateTime.now(), balanceIssues(outstanding), shareIssues, interimIssues, requestIssues);
    }

    private List<BalanceIssue> balanceIssues(List<TransactionSharingMember> outstanding) {
        Map<UUID, Long> total = new HashMap<>();
        Map<UUID, Map<UUID, Long>> byGroup = new HashMap<>();
        for (TransactionSharingMember s : outstanding) {
            UUID debtor = s.getUser().getId();
            UUID payer = s.getTransaction().getPayer().getId();
            UUID group = s.getTransaction().getGroup().getId();
            long amount = s.getShareAmount();
            total.merge(debtor, -amount, Long::sum);
            total.merge(payer, amount, Long::sum);
            var g = byGroup.computeIfAbsent(group, k -> new HashMap<>());
            g.merge(debtor, -amount, Long::sum);
            g.merge(payer, amount, Long::sum);
        }
        List<BalanceIssue> out = new ArrayList<>();
        for (User u : users.findAll()) {
            long stored = u.getBalance() != null ? u.getBalance() : 0L;
            long derived = total.getOrDefault(u.getId(), 0L);
            if (stored != derived) out.add(new BalanceIssue(u.getId(), u.getFullName(), u.getEmail(), null, null, stored, derived));
        }
        for (GroupMember m : members.findAll()) {
            long stored = m.getBalance() != null ? m.getBalance() : 0L;
            long derived = byGroup.getOrDefault(m.getGroup().getId(), Map.of()).getOrDefault(m.getUser().getId(), 0L);
            if (stored != derived) out.add(new BalanceIssue(m.getUser().getId(), m.getUser().getFullName(),
                    m.getUser().getEmail(), m.getGroup().getId(), m.getGroup().getName(), stored, derived));
        }
        out.sort(Comparator.comparing((BalanceIssue b) -> Objects.toString(b.userName(), ""))
                .thenComparing(b -> b.groupName() == null ? "" : b.groupName()));
        return out;
    }

    private ShareIssue shareIssue(String type, TransactionSharingMember s, List<UUID> prIds) {
        Transaction tx = s.getTransaction();
        return new ShareIssue(type, s.getId(), tx.getId(), tx.getTitle(), tx.getGroup().getId(), tx.getGroup().getName(),
                s.getUser().getFullName(), tx.getPayer().getFullName(), s.getShareAmount(),
                Boolean.TRUE.equals(s.getIsPaid()), tx.getCreatedAt(), prIds);
    }

    private RequestIssue requestIssue(String type, PaymentRequest pr) {
        Group g = pr.getGroup() != null ? pr.getGroup() : (pr.getTransaction() != null ? pr.getTransaction().getGroup() : null);
        return new RequestIssue(type, pr.getId(), g != null ? g.getName() : null, pr.getDebtor().getFullName(),
                pr.getCreditor().getFullName(), pr.getAmount() != null ? pr.getAmount() : 0L,
                pr.getStatus().name(), pr.getCreatedAt());
    }

    /**
     * Ghi đè số dư lưu bằng số dư suy ra từ bill UNPAID. Chỉ đúng khi bill đã phản ánh đúng thực tế:
     * xử lý bill bị bỏ sót và giao dịch tạm treo trước.
     */
    @Transactional
    public List<BalanceChange> recalculate(Collection<UUID> userIds, String reason) {
        String why = AdminAuditService.requireReason(reason);
        Set<UUID> ids = (userIds == null || userIds.isEmpty())
                ? users.findAll().stream().map(User::getId).collect(Collectors.toSet())
                : new HashSet<>(userIds);
        Map<String, BalanceChange> before = new LinkedHashMap<>();
        for (User u : users.findAllById(ids)) {
            before.put(u.getId() + ":", new BalanceChange(u.getId(), u.getFullName(), null, null, nz(u.getBalance()), 0));
            for (GroupMember m : members.findByUserId(u.getId())) {
                before.put(u.getId() + ":" + m.getGroup().getId(), new BalanceChange(u.getId(), u.getFullName(),
                        m.getGroup().getId(), m.getGroup().getName(), nz(m.getBalance()), 0));
            }
        }
        transactionService.recalculateBalances(ids);
        AdminTransactionService.DerivedBalances derived = transactionService.deriveBalances(ids);
        List<BalanceChange> changes = new ArrayList<>();
        for (BalanceChange b : before.values()) {
            long after = b.groupId() == null ? derived.user(b.userId()) : derived.member(b.groupId(), b.userId());
            if (after != b.before()) changes.add(new BalanceChange(b.userId(), b.userName(), b.groupId(), b.groupName(), b.before(), after));
        }
        audit.record("BALANCE_RECALCULATE", "USER", ids.size() == 1 ? ids.iterator().next() : null, why,
                Map.of("userCount", ids.size(), "changes", changes));
        return changes;
    }

    /**
     * Đánh dấu PAID các bill đã được trả qua đường khác (vd. bill B–C bị bỏ sót sau cấn trừ).
     * Không đổi số dư lưu: số dư lưu đã phản ánh khoản đã trả, chỉ bill là lệch.
     */
    @Transactional
    public int markSharesPaid(Collection<UUID> shareIds, String reason) {
        String why = AdminAuditService.requireReason(reason);
        if (shareIds == null || shareIds.isEmpty()) throw new AppException("Chưa chọn phần chia nào", HttpStatus.BAD_REQUEST);
        Set<UUID> ids = new LinkedHashSet<>(shareIds);
        List<TransactionSharingMember> found = shares.findAllById(ids);
        if (found.size() != ids.size()) throw new AppException("Một số phần chia không còn tồn tại. Hãy tải lại.", HttpStatus.CONFLICT);
        Map<UUID, List<AdminTransactionService.ShareLink>> links = transactionService.linksForShares(ids);
        LocalDateTime now = LocalDateTime.now();
        List<Map<String, Object>> detail = new ArrayList<>();
        for (TransactionSharingMember s : found) {
            if (Boolean.TRUE.equals(s.getIsPaid())) throw new AppException("Phần chia đã được trả rồi. Hãy tải lại.", HttpStatus.CONFLICT);
            if (Boolean.TRUE.equals(s.getTransaction().getIsAdjustment()))
                throw new AppException("Không đánh dấu giao dịch tạm cấn trừ; hãy dùng thao tác xóa giao dịch tạm", HttpStatus.BAD_REQUEST);
            if (links.getOrDefault(s.getId(), List.of()).stream().anyMatch(l -> ACTIVE.contains(l.status())))
                throw new AppException("Phần chia đang thuộc yêu cầu thanh toán chưa hoàn tất", HttpStatus.CONFLICT);
            s.setIsPaid(true);
            s.setPaidAt(now);
            detail.add(Map.of("shareId", s.getId(), "transaction", s.getTransaction().getTitle(),
                    "debtor", s.getUser().getFullName(), "payer", s.getTransaction().getPayer().getFullName(),
                    "amount", s.getShareAmount()));
        }
        audit.record("SHARES_MARK_PAID", "SHARE", ids.size() == 1 ? ids.iterator().next() : null, why,
                Map.of("shares", detail));
        return found.size();
    }

    /** Xóa giao dịch tạm không còn yêu cầu nào để tự xóa nó. Số dư lưu không đổi (giao dịch tạm không tác động số dư lưu). */
    @Transactional
    public void deleteInterim(UUID transactionId, String reason) {
        String why = AdminAuditService.requireReason(reason);
        Transaction tx = transactions.findById(transactionId)
                .orElseThrow(() -> new AppException("Giao dịch không tồn tại", HttpStatus.NOT_FOUND));
        if (!Boolean.TRUE.equals(tx.getIsAdjustment()))
            throw new AppException("Chỉ xóa được giao dịch điều chỉnh/tạm ở đây", HttpStatus.BAD_REQUEST);
        if (tx.getRelatedPaymentRequestId() != null) {
            requests.findById(tx.getRelatedPaymentRequestId()).ifPresent(pr -> {
                if (ACTIVE.contains(pr.getStatus()))
                    throw new AppException("Giao dịch tạm đang chờ yêu cầu thanh toán liên quan hoàn tất; chưa thể xóa", HttpStatus.CONFLICT);
            });
        }
        if (!requests.findLinkedToTransaction(transactionId).isEmpty())
            throw new AppException("Giao dịch đang được yêu cầu thanh toán tham chiếu", HttpStatus.CONFLICT);
        List<TransactionSharingMember> current = shares.findByTransactionId(transactionId);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("title", tx.getTitle());
        detail.put("amount", tx.getTotalAmount());
        detail.put("payer", tx.getPayer().getFullName());
        detail.put("adjustmentType", tx.getAdjustmentType());
        detail.put("relatedPaymentRequestId", tx.getRelatedPaymentRequestId());
        detail.put("debtors", current.stream().map(s -> s.getUser().getFullName() + ": " + s.getShareAmount()
                + (Boolean.TRUE.equals(s.getIsPaid()) ? " (đã trả)" : "")).toList());
        shares.deleteAll(current);
        shares.flush();
        transactions.delete(tx);
        transactions.flush();
        audit.record("INTERIM_DELETE", "TRANSACTION", transactionId, why, detail);
    }

    private static long nz(Long v) { return v != null ? v : 0L; }
}
