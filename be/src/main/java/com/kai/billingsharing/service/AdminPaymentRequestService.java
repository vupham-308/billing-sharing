package com.kai.billingsharing.service;

import com.kai.billingsharing.dto.response.PageResponse;
import com.kai.billingsharing.dto.response.PaymentRequestBreakdownResponse;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.EmailType;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.*;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminPaymentRequestService {
    private final PaymentRequestRepository requests;
    private final TransactionRepository transactions;
    private final TransactionSharingMemberRepository shares;
    private final PaymentRequestService paymentRequestService;
    private final AdminAuditService audit;

    public record Row(UUID id, String identify, UUID groupId, String groupName, UUID debtorId, String debtorName,
                      UUID creditorId, String creditorName, long amount, String status, LocalDateTime createdAt,
                      LocalDateTime completedAt, boolean netting, int interimPlanCount) {}

    public record ShareRow(UUID shareId, UUID transactionId, String title, String payerName, String debtorName,
                           long amount, boolean isPaid, boolean isAdjustment, LocalDateTime transactionCreatedAt) {}

    public record PlanRow(UUID counterpartId, String counterpartStatus, String counterpartDebtor,
                          String counterpartCreditor, long amount, String payerName, String debtorName, String title) {}

    public record InterimRow(UUID transactionId, String title, String payerName, String debtorName, long amount,
                             boolean isPaid, LocalDateTime createdAt) {}

    public record Detail(Row request, String note, Long originalAmount, Long nettedAmount,
                         PaymentRequestBreakdownResponse breakdown, List<ShareRow> shares, List<PlanRow> interimPlans,
                         List<InterimRow> waitingInterims, List<Row> cancelGroup, List<String> cancelBlockers) {}

    @Transactional(readOnly = true)
    public PageResponse<Row> list(UUID groupId, PaymentRequestStatus status, String search, int page, int size) {
        Specification<PaymentRequest> filter = (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            var group = root.join("group", JoinType.LEFT);
            var tx = root.join("transaction", JoinType.LEFT);
            var txGroup = tx.join("group", JoinType.LEFT);
            if (groupId != null) conditions.add(cb.or(cb.equal(group.get("id"), groupId), cb.equal(txGroup.get("id"), groupId)));
            if (status != null) conditions.add(cb.equal(root.get("status"), status));
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                var debtor = root.join("debtor", JoinType.LEFT);
                var creditor = root.join("creditor", JoinType.LEFT);
                conditions.add(cb.or(
                        cb.like(cb.lower(debtor.get("fullName")), pattern, '\\'),
                        cb.like(cb.lower(debtor.get("email")), pattern, '\\'),
                        cb.like(cb.lower(creditor.get("fullName")), pattern, '\\'),
                        cb.like(cb.lower(creditor.get("email")), pattern, '\\'),
                        cb.like(cb.lower(root.get("identify")), pattern, '\\')));
            }
            return cb.and(conditions.toArray(new Predicate[0]));
        };
        var result = requests.findAll(filter, PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        return PageResponse.of(result, result.getContent().stream().map(this::row).toList());
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID id) {
        PaymentRequest pr = find(id);
        PaymentRequestBreakdownResponse breakdown = paymentRequestService.parseBreakdownJson(pr.getBreakdownJson());

        List<ShareRow> shareRows = new ArrayList<>();
        for (TransactionSharingMember s : sharesOf(pr)) {
            Transaction tx = s.getTransaction();
            shareRows.add(new ShareRow(s.getId(), tx.getId(), tx.getTitle(), tx.getPayer().getFullName(),
                    s.getUser().getFullName(), nz(s.getShareAmount()), Boolean.TRUE.equals(s.getIsPaid()),
                    Boolean.TRUE.equals(tx.getIsAdjustment()), tx.getCreatedAt()));
        }
        shareRows.sort(Comparator.comparing(ShareRow::transactionCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())));

        List<PlanRow> plans = new ArrayList<>();
        if (breakdown != null && breakdown.getInterimPlans() != null) {
            for (var plan : breakdown.getInterimPlans()) {
                PaymentRequest counterpart = plan.getCounterpartPaymentRequestId() == null ? null
                        : requests.findById(plan.getCounterpartPaymentRequestId()).orElse(null);
                plans.add(new PlanRow(plan.getCounterpartPaymentRequestId(),
                        counterpart != null ? counterpart.getStatus().name() : "MISSING",
                        counterpart != null ? counterpart.getDebtor().getFullName() : null,
                        counterpart != null ? counterpart.getCreditor().getFullName() : null,
                        nz(plan.getAmount()), userName(plan.getPayerId()), userName(plan.getDebtorId()), plan.getTitle()));
            }
        }

        List<InterimRow> interims = new ArrayList<>();
        for (Transaction tx : transactions.findByRelatedPaymentRequestId(id)) {
            for (TransactionSharingMember s : shares.findByTransactionId(tx.getId())) {
                interims.add(new InterimRow(tx.getId(), tx.getTitle(), tx.getPayer().getFullName(),
                        s.getUser().getFullName(), nz(s.getShareAmount()), Boolean.TRUE.equals(s.getIsPaid()), tx.getCreatedAt()));
            }
        }

        List<PaymentRequest> group = cancelGroup(pr);
        return new Detail(row(pr), pr.getNote(), pr.getOriginalAmount(), pr.getNettedAmount(), breakdown,
                shareRows, plans, interims, group.stream().map(this::row).toList(), cancelBlockers(group));
    }

    /** Admin xác nhận đã nhận tiền (tiền mặt, webhook lỗi...): đi qua đúng luồng hoàn tất thường. */
    @Transactional
    public Row complete(UUID id, String reason) {
        String why = AdminAuditService.requireReason(reason);
        PaymentRequest pr = find(id);
        if (pr.getStatus() == PaymentRequestStatus.COMPLETED)
            throw new AppException("Yêu cầu đã hoàn tất", HttpStatus.CONFLICT);
        if (pr.getStatus() == PaymentRequestStatus.CANCELLED)
            throw new AppException("Yêu cầu đã bị hủy", HttpStatus.CONFLICT);
        String previous = pr.getStatus().name();
        paymentRequestService.completePaymentInternal(pr, "ADMIN");
        audit.record("PAYMENT_REQUEST_COMPLETE", "PAYMENT_REQUEST", id, why, Map.of(
                "previousStatus", previous, "debtor", pr.getDebtor().getFullName(),
                "creditor", pr.getCreditor().getFullName(), "amount", nz(pr.getAmount())));
        return row(pr);
    }

    /**
     * Hủy yêu cầu kèm mọi yêu cầu liên kết qua kế hoạch giao dịch tạm (cùng một cụm cấn trừ).
     * Yêu cầu chuyển sang CANCELLED và giữ liên kết bill để tra cứu; bill không còn thuộc yêu cầu đang chờ
     * nào nên được cấn trừ lại ở kỳ sao kê sau.
     */
    @Transactional
    public List<UUID> cancel(UUID id, String reason) {
        String why = AdminAuditService.requireReason(reason);
        PaymentRequest pr = find(id);
        List<PaymentRequest> group = cancelGroup(pr);
        List<String> blockers = cancelBlockers(group);
        if (pr.getStatus() == PaymentRequestStatus.CANCELLED)
            throw new AppException("Yêu cầu đã bị hủy", HttpStatus.CONFLICT);
        if (!blockers.isEmpty()) throw new AppException(String.join("; ", blockers), HttpStatus.CONFLICT);

        List<Map<String, Object>> snapshots = new ArrayList<>();
        for (PaymentRequest item : group) {
            Map<String, Object> snap = new LinkedHashMap<>();
            snap.put("id", item.getId());
            snap.put("identify", item.getIdentify());
            snap.put("status", item.getStatus().name());
            snap.put("debtor", item.getDebtor().getFullName());
            snap.put("creditor", item.getCreditor().getFullName());
            snap.put("amount", item.getAmount());
            snap.put("createdAt", item.getCreatedAt());
            snap.put("shareIds", sharesOf(item).stream().map(TransactionSharingMember::getId).toList());
            snapshots.add(snap);
        }
        Map<UUID, PaymentRequestStatus> previous = new HashMap<>();
        for (PaymentRequest item : group) {
            previous.put(item.getId(), item.getStatus());
            item.setStatus(PaymentRequestStatus.CANCELLED);
        }
        requests.saveAll(group);
        audit.record("PAYMENT_REQUEST_CANCEL", "PAYMENT_REQUEST", id, why, Map.of("cancelled", snapshots));
        for (PaymentRequest item : group) notifyCancelled(item, previous.get(item.getId()));
        return group.stream().map(PaymentRequest::getId).toList();
    }

    private final GroupMemberRepository groupMembers;

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.SERIALIZABLE)
    public Row changeStatus(UUID id, PaymentRequestStatus status, String reason) {
        String why = AdminAuditService.requireReason(reason);
        if (status == null) throw new AppException("Chưa chọn trạng thái", HttpStatus.BAD_REQUEST);
        PaymentRequest pr = find(id);
        Group targetGroup = pr.getGroup() != null ? pr.getGroup() : (pr.getTransaction() != null ? pr.getTransaction().getGroup() : null);
        if (targetGroup != null && targetGroup.getDeletedAt() != null)
            throw new AppException("Nhóm đã bị xóa, không thể thay đổi thanh toán", HttpStatus.CONFLICT);
        PaymentRequestStatus before = pr.getStatus();
        if (before == status) return row(pr);
        // Reopening an old request must not claim bills used by a newer settlement.
        Set<UUID> ownShares = new HashSet<>();
        sharesOf(pr).forEach(s -> ownShares.add(s.getId()));
        Set<PaymentRequest> overlapping = new HashSet<>();
        sharesOf(pr).stream().map(s -> s.getTransaction().getId()).distinct()
                .forEach(transactionId -> overlapping.addAll(requests.findLinkedToTransaction(transactionId)));
        for (PaymentRequest other : overlapping) {
            if (other.getId().equals(id) || other.getStatus() == PaymentRequestStatus.CANCELLED) continue;
            if (sharesOf(other).stream().anyMatch(s -> ownShares.contains(s.getId())))
                throw new AppException("Bill đã thuộc yêu cầu khác. Cần xử lý yêu cầu liên quan trước khi đổi trạng thái.", HttpStatus.CONFLICT);
        }
        if (status == PaymentRequestStatus.CANCELLED && before != PaymentRequestStatus.COMPLETED) {
            cancel(id, why);
            return row(pr);
        }
        List<PaymentRequest> linked = cancelGroup(pr);
        if (before == PaymentRequestStatus.COMPLETED) {
            for (var share : sharesOf(pr)) {
                share.setIsPaid(false);
                share.setPaidAt(null);
                shares.save(share);
            }
            long amount = nz(pr.getAmount());
            User debtor = pr.getDebtor(), creditor = pr.getCreditor();
            debtor.setBalance(nz(debtor.getBalance()) - amount);
            creditor.setBalance(nz(creditor.getBalance()) + amount);
            users.save(debtor); users.save(creditor);
            Group g = pr.getGroup() != null ? pr.getGroup() : (pr.getTransaction() != null ? pr.getTransaction().getGroup() : null);
            if (g != null) {
                groupMembers.findByGroupIdAndUserId(g.getId(), debtor.getId()).ifPresent(m -> { m.setBalance(nz(m.getBalance()) - amount); groupMembers.save(m); });
                groupMembers.findByGroupIdAndUserId(g.getId(), creditor.getId()).ifPresent(m -> { m.setBalance(nz(m.getBalance()) + amount); groupMembers.save(m); });
            }
        } else if (before == PaymentRequestStatus.CANCELLED && sharesOf(pr).stream().anyMatch(s -> Boolean.TRUE.equals(s.getIsPaid()))) {
            throw new AppException("Bill đã được thanh toán qua luồng khác, không thể mở lại yêu cầu.", HttpStatus.CONFLICT);
        }
        pr.setCompletedAt(null);
        pr.setDebtorConfirmedAt(status == PaymentRequestStatus.WAITING_APPROVE ? LocalDateTime.now() : null);
        pr.setStatus(status == PaymentRequestStatus.COMPLETED || status == PaymentRequestStatus.CANCELLED ? PaymentRequestStatus.PENDING : status);
        requests.save(pr);
        if (status == PaymentRequestStatus.COMPLETED) paymentRequestService.completePaymentInternal(pr, "ADMIN");
        // Rebuild intermediate debts for the affected settlement component.
        for (PaymentRequest item : linked) {
            for (Transaction interim : transactions.findByRelatedPaymentRequestId(item.getId())) {
                shares.deleteByTransactionId(interim.getId());
                transactions.delete(interim);
            }
        }
        transactions.flush();
        for (PaymentRequest item : linked) {
            if (item.getStatus() == PaymentRequestStatus.COMPLETED) {
                var breakdown = paymentRequestService.parseBreakdownJson(item.getBreakdownJson());
                if (breakdown != null) paymentRequestService.createPlannedInterimAdjustments(item, breakdown);
            }
        }
        if (status == PaymentRequestStatus.CANCELLED) cancel(id, why);
        audit.record("PAYMENT_REQUEST_STATUS_CHANGE", "PAYMENT_REQUEST", id, why,
                Map.of("previousStatus", before.name(), "status", status.name()));
        return row(pr);
    }

    /** Cụm yêu cầu liên kết với nhau qua interimPlans (theo cả hai chiều). */
    private List<PaymentRequest> cancelGroup(PaymentRequest start) {
        Map<UUID, PaymentRequest> seen = new LinkedHashMap<>();
        Deque<PaymentRequest> queue = new ArrayDeque<>();
        queue.add(start);
        seen.put(start.getId(), start);
        while (!queue.isEmpty()) {
            PaymentRequest cur = queue.poll();
            List<PaymentRequest> neighbours = new ArrayList<>();
            PaymentRequestBreakdownResponse br = paymentRequestService.parseBreakdownJson(cur.getBreakdownJson());
            if (br != null && br.getInterimPlans() != null) {
                for (var plan : br.getInterimPlans()) {
                    if (plan.getCounterpartPaymentRequestId() != null)
                        requests.findById(plan.getCounterpartPaymentRequestId()).ifPresent(neighbours::add);
                }
            }
            for (PaymentRequest other : requests.findByBreakdownJsonContaining(cur.getId().toString())) {
                PaymentRequestBreakdownResponse obr = paymentRequestService.parseBreakdownJson(other.getBreakdownJson());
                if (obr != null && obr.getInterimPlans() != null && obr.getInterimPlans().stream()
                        .anyMatch(p -> cur.getId().equals(p.getCounterpartPaymentRequestId()))) {
                    neighbours.add(other);
                }
            }
            for (PaymentRequest n : neighbours) {
                if (seen.putIfAbsent(n.getId(), n) == null) queue.add(n);
            }
        }
        return new ArrayList<>(seen.values());
    }

    private List<String> cancelBlockers(List<PaymentRequest> group) {
        List<String> blockers = new ArrayList<>();
        for (PaymentRequest pr : group) {
            String label = pr.getDebtor().getFullName() + " → " + pr.getCreditor().getFullName() + " (" + nz(pr.getAmount()) + "đ)";
            if (pr.getStatus() == PaymentRequestStatus.COMPLETED)
                blockers.add("Yêu cầu " + label + " trong cùng cụm cấn trừ đã hoàn tất");
            boolean waitingInterim = transactions.findByRelatedPaymentRequestId(pr.getId()).stream()
                    .anyMatch(tx -> shares.findByTransactionId(tx.getId()).stream().anyMatch(s -> !Boolean.TRUE.equals(s.getIsPaid())));
            if (waitingInterim)
                blockers.add("Có giao dịch tạm đang chờ yêu cầu " + label + " hoàn tất");
        }
        return blockers;
    }

    private List<TransactionSharingMember> sharesOf(PaymentRequest pr) {
        Map<UUID, TransactionSharingMember> result = new LinkedHashMap<>();
        for (TransactionSharingMember s : pr.getSharingMembers()) if (s != null) result.putIfAbsent(s.getId(), s);
        if (pr.getSharingMember() != null) result.putIfAbsent(pr.getSharingMember().getId(), pr.getSharingMember());
        return new ArrayList<>(result.values());
    }

    private Row row(PaymentRequest pr) {
        Group g = pr.getGroup() != null ? pr.getGroup() : (pr.getTransaction() != null ? pr.getTransaction().getGroup() : null);
        PaymentRequestBreakdownResponse br = paymentRequestService.parseBreakdownJson(pr.getBreakdownJson());
        boolean netting = br != null && (nz(br.getTransferredDebtAmount()) > 0 || nz(br.getOffsetCreditAmount()) > 0
                || nz(br.getCycleOffsetAmount()) > 0 || nz(br.getNettedCredit()) > 0);
        int plans = br != null && br.getInterimPlans() != null ? br.getInterimPlans().size() : 0;
        return new Row(pr.getId(), pr.getIdentify(), g != null ? g.getId() : null, g != null ? g.getName() : null,
                pr.getDebtor().getId(), pr.getDebtor().getFullName(), pr.getCreditor().getId(),
                pr.getCreditor().getFullName(), nz(pr.getAmount()), pr.getStatus().name(), pr.getCreatedAt(),
                pr.getCompletedAt(), netting, plans);
    }

    private final UserRepository users;
    private final EmailOutboxService emailOutboxService;
    private final EmailService emailService;

    /**
     * Báo cho người nợ và người nhận. Không gửi lý do hủy (lý do là ghi chú nội bộ của admin).
     * Outbox chống trùng theo businessKey; lỗi ghi email không làm hỏng thao tác hủy.
     */
    private void notifyCancelled(PaymentRequest pr, PaymentRequestStatus previousStatus) {
        Group g = pr.getGroup() != null ? pr.getGroup() : (pr.getTransaction() != null ? pr.getTransaction().getGroup() : null);
        if (g != null && !g.allowsEmail(EmailType.PAYMENT_CANCELLED)) return;
        String groupText = g != null ? " trong nhóm \"" + g.getName() + "\"" : "";
        long amount = nz(pr.getAmount());
        String amountText = String.format("%,d", amount).replace(',', '.') + "đ";
        String actionUrl = emailService.getDashboardUrl() + "/payment-requests/" + pr.getId();
        boolean debtorSaidPaid = previousStatus == PaymentRequestStatus.WAITING_APPROVE;

        String debtorMessage = "Yêu cầu thanh toán " + amountText + " cho " + pr.getCreditor().getFullName() + groupText
                + " đã được quản trị viên hủy. Bạn không cần chuyển khoản cho yêu cầu này nữa. "
                + "Các khoản chi tiêu liên quan sẽ được tính lại ở kỳ sao kê tiếp theo."
                + (debtorSaidPaid ? " Bạn đã báo chuyển tiền cho yêu cầu này: nếu đã chuyển thật, hãy liên hệ quản trị viên để được ghi nhận." : "");
        String creditorMessage = "Yêu cầu nhận " + amountText + " từ " + pr.getDebtor().getFullName() + groupText
                + " đã được quản trị viên hủy. Các khoản chi tiêu liên quan sẽ được tính lại ở kỳ sao kê tiếp theo. "
                + "Nếu bạn đã nhận tiền cho yêu cầu này, hãy liên hệ quản trị viên để được ghi nhận.";

        send(pr, pr.getDebtor(), "debtor", debtorMessage, amount, actionUrl);
        send(pr, pr.getCreditor(), "creditor", creditorMessage, amount, actionUrl);
    }

    private void send(PaymentRequest pr, User recipient, String role, String message, long amount, String actionUrl) {
        if (recipient == null || recipient.getEmail() == null || recipient.getEmail().isBlank()) return;
        try {
            String html = emailService.buildPaymentNotificationHtml("Yêu Cầu Thanh Toán Đã Bị Hủy",
                    recipient.getFullName(), message, amount, paymentRequestService.resolveTransactionTitle(pr),
                    "Xem Chi Tiết Yêu Cầu", actionUrl);
            emailOutboxService.recordOutbox(EmailType.PAYMENT_CANCELLED, recipient.getEmail(), recipient.getFullName(),
                    "Yêu cầu thanh toán đã bị hủy: " + pr.getDebtor().getFullName() + " → " + pr.getCreditor().getFullName(),
                    html, null, "PAYMENT_CANCELLED:" + pr.getId() + ":" + role, null);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(AdminPaymentRequestService.class)
                    .error("Lỗi ghi email hủy yêu cầu {} cho {}: {}", pr.getId(), role, e.getMessage());
        }
    }

    private String userName(UUID id) {
        return id == null ? null : users.findById(id).map(User::getFullName).orElse(null);
    }

    private PaymentRequest find(UUID id) {
        return requests.findById(id).orElseThrow(() -> new AppException("Yêu cầu thanh toán không tồn tại", HttpStatus.NOT_FOUND));
    }

    private static long nz(Long v) { return v != null ? v : 0L; }
}
