package com.kai.billingsharing.service;

import com.kai.billingsharing.dto.response.*;
import com.kai.billingsharing.dto.request.AdminTransactionUpdateRequest;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.repository.*;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.time.LocalDateTime;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminTransactionService {
    private static final Set<PaymentRequestStatus> ACTIVE =
            EnumSet.of(PaymentRequestStatus.PENDING, PaymentRequestStatus.WAITING_APPROVE);

    private final TransactionRepository transactions;
    private final TransactionSharingMemberRepository shares;
    private final PaymentRequestRepository requests;
    private final GroupMemberRepository members;
    private final UserRepository users;
    private final AdminAuditService audit;

    /** Một yêu cầu thanh toán chứa phần chia. */
    public record ShareLink(UUID paymentRequestId, PaymentRequestStatus status) {}

    @Transactional(readOnly = true)
    public List<GroupMemberResponse> groupMembers(UUID transactionId) {
        Transaction tx = find(transactionId);
        return members.findByGroupId(tx.getGroup().getId()).stream()
                .map(m -> GroupMemberResponse.builder().id(m.getId()).userId(m.getUser().getId())
                        .fullName(m.getUser().getFullName()).email(m.getUser().getEmail()).build())
                .sorted(Comparator.comparing(GroupMemberResponse::getFullName, Comparator.nullsLast(String::compareTo)))
                .toList();
    }

    @Transactional
    public void update(UUID id, AdminTransactionUpdateRequest request) {
        Transaction tx = find(id);
        var current = shares.findByTransactionId(id);
        var incoming = new HashMap<UUID, AdminTransactionUpdateRequest.ShareUpdate>();
        var additions = new ArrayList<TransactionSharingMember>();
        Set<UUID> participants = current.stream().map(s -> s.getUser().getId()).collect(Collectors.toSet());
        long sum = 0;
        for (var item : request.sharingMembers()) {
            if (item.id() != null) {
                if (incoming.put(item.id(), item) != null) bad("Phần chia bị trùng");
            } else {
                if (item.userId() == null || !participants.add(item.userId())) bad("Thành viên phần chia không hợp lệ hoặc bị trùng");
                if (item.shareAmount() <= 0) bad("Phần chia mới phải lớn hơn 0");
                var member = members.findByGroupIdAndUserId(tx.getGroup().getId(), item.userId())
                        .orElseThrow(() -> new AppException("Người được chia tiền không thuộc nhóm hóa đơn", HttpStatus.BAD_REQUEST));
                boolean payer = item.userId().equals(tx.getPayer().getId());
                if (payer && !item.isPaid()) bad("Phần của người ứng tiền phải là đã trả");
                additions.add(TransactionSharingMember.builder().transaction(tx).user(member.getUser())
                        .shareAmount(item.shareAmount()).isPaid(item.isPaid())
                        .paidAt(item.isPaid() ? LocalDateTime.now() : null).build());
            }
            try { sum = Math.addExact(sum, item.shareAmount()); }
            catch (ArithmeticException e) { bad("Tổng phần chia quá lớn"); }
        }
        if (sum != request.totalAmount()) bad("Tổng phần chia phải bằng tổng hóa đơn");
        if (!incoming.keySet().equals(current.stream().map(TransactionSharingMember::getId).collect(Collectors.toSet())))
            bad("Danh sách phần chia đã thay đổi. Hãy tải lại hóa đơn.");
        boolean amountsChanged = !additions.isEmpty() || !tx.getTotalAmount().equals(request.totalAmount()) ||
                current.stream().anyMatch(s -> !s.getShareAmount().equals(incoming.get(s.getId()).shareAmount()));
        boolean statusChanged = current.stream().anyMatch(s -> !Objects.equals(s.getIsPaid(), incoming.get(s.getId()).isPaid()));
        var linked = links(tx);
        if (amountsChanged || statusChanged) requireFinished(linked);
        if (amountsChanged && (!linked.isEmpty() || Boolean.TRUE.equals(tx.getIsAdjustment())))
            throw new AppException("Không thể đổi số tiền hóa đơn đã có lịch sử thanh toán hoặc điều chỉnh cấn trừ", HttpStatus.CONFLICT);
        // Đổi tiền hoặc trạng thái thanh toán ảnh hưởng số dư: bắt buộc có lý do để ghi nhật ký.
        String reason = (amountsChanged || statusChanged) ? AdminAuditService.requireReason(request.reason())
                : (request.reason() == null || request.reason().isBlank() ? null : request.reason().trim());
        Map<String, Object> before = snapshot(tx, current);
        LocalDateTime now = LocalDateTime.now();
        for (var s : current) {
            var next = incoming.get(s.getId());
            if (s.getUser().getId().equals(tx.getPayer().getId()) && !next.isPaid()) bad("Phần của người ứng tiền phải là đã trả");
            if (!Objects.equals(s.getIsPaid(), next.isPaid())) s.setPaidAt(next.isPaid() ? now : null);
            s.setIsPaid(next.isPaid());
            s.setShareAmount(next.shareAmount());
        }
        current.addAll(shares.saveAll(additions));
        tx.setTitle(request.title().trim());
        tx.setTotalAmount(request.totalAmount());
        shares.flush();
        recalculateBalances(affectedUsers(tx, current));
        audit.record("TRANSACTION_UPDATE", "TRANSACTION", tx.getId(), reason,
                Map.of("before", before, "after", snapshot(tx, current)));
    }

    @Transactional
    public void delete(UUID id, boolean adjustBalances, String reason) {
        String why = AdminAuditService.requireReason(reason);
        Transaction tx = find(id);
        var current = shares.findByTransactionId(id);
        var linked = links(tx);
        requireFinished(linked);
        Set<UUID> affected = affectedUsers(tx, current);
        Map<String, Object> before = snapshot(tx, current);
        // Keep completed payment records and their immutable statement breakdowns.
        for (var pr : linked) {
            if (pr.getGroup() == null) pr.setGroup(tx.getGroup());
            pr.getSharingMembers().removeIf(s -> s.getTransaction().getId().equals(id));
            if (pr.getSharingMember() != null && pr.getSharingMember().getTransaction().getId().equals(id)) pr.setSharingMember(null);
            if (pr.getTransaction() != null && pr.getTransaction().getId().equals(id)) pr.setTransaction(null);
        }
        requests.flush();
        shares.deleteAll(current);
        shares.flush();
        transactions.delete(tx);
        transactions.flush();
        if (adjustBalances) recalculateBalances(affected);
        audit.record("TRANSACTION_DELETE", "TRANSACTION", id, why,
                Map.of("deleted", before, "adjustBalances", adjustBalances));
    }

    private Transaction find(UUID id) {
        return transactions.findById(id).orElseThrow(() -> new AppException("Hóa đơn không tồn tại", HttpStatus.NOT_FOUND));
    }

    private List<PaymentRequest> links(Transaction tx) {
        var linked = new ArrayList<>(requests.findLinkedToTransaction(tx.getId()));
        if (tx.getRelatedPaymentRequestId() != null)
            requests.findById(tx.getRelatedPaymentRequestId()).ifPresent(pr -> { if (!linked.contains(pr)) linked.add(pr); });
        return linked;
    }

    private void requireFinished(List<PaymentRequest> linked) {
        if (linked.stream().anyMatch(pr -> ACTIVE.contains(pr.getStatus())))
            throw new AppException("Hóa đơn đang thuộc yêu cầu thanh toán chưa hoàn tất; chưa thể đổi số tiền, trạng thái hoặc xóa", HttpStatus.CONFLICT);
    }

    private Set<UUID> affectedUsers(Transaction tx, List<TransactionSharingMember> current) {
        Set<UUID> ids = current.stream().map(s -> s.getUser().getId()).collect(Collectors.toSet());
        ids.add(tx.getPayer().getId());
        return ids;
    }

    private Map<String, Object> snapshot(Transaction tx, List<TransactionSharingMember> current) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", tx.getTitle());
        m.put("totalAmount", tx.getTotalAmount());
        m.put("groupName", tx.getGroup() != null ? tx.getGroup().getName() : null);
        m.put("payerName", tx.getPayer() != null ? tx.getPayer().getFullName() : null);
        m.put("isAdjustment", Boolean.TRUE.equals(tx.getIsAdjustment()));
        m.put("shares", current.stream().map(s -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", s.getId());
            item.put("user", s.getUser().getFullName());
            item.put("amount", s.getShareAmount());
            item.put("isPaid", Boolean.TRUE.equals(s.getIsPaid()));
            return item;
        }).toList());
        return m;
    }

    /**
     * Số dư suy ra từ các phần chia UNPAID (mọi nhóm, kể cả giao dịch tạm cấn trừ).
     * Trả về [tổng theo user, theo nhóm → user].
     */
    public DerivedBalances deriveBalances(Collection<UUID> userIds) {
        Map<UUID, Long> total = new HashMap<>();
        Map<UUID, Map<UUID, Long>> byGroup = new HashMap<>();
        Set<UUID> affected = new HashSet<>(userIds);
        if (affected.isEmpty()) return new DerivedBalances(total, byGroup);
        for (var chunk : chunks(affected)) {
            for (var share : shares.findOutstandingForUsers(chunk)) {
                UUID debtorId = share.getUser().getId();
                UUID payerId = share.getTransaction().getPayer().getId();
                UUID groupId = share.getTransaction().getGroup().getId();
                var group = byGroup.computeIfAbsent(groupId, key -> new HashMap<>());
                // Một share có thể xuất hiện ở hai chunk (debtor ở chunk này, payer ở chunk khác):
                // chỉ cộng phía thuộc chunk hiện tại.
                if (chunk.contains(debtorId)) {
                    total.merge(debtorId, -share.getShareAmount(), Math::addExact);
                    group.merge(debtorId, -share.getShareAmount(), Math::addExact);
                }
                if (chunk.contains(payerId)) {
                    total.merge(payerId, share.getShareAmount(), Math::addExact);
                    group.merge(payerId, share.getShareAmount(), Math::addExact);
                }
            }
        }
        return new DerivedBalances(total, byGroup);
    }

    public record DerivedBalances(Map<UUID, Long> total, Map<UUID, Map<UUID, Long>> byGroup) {
        public long user(UUID userId) { return total.getOrDefault(userId, 0L); }
        public long member(UUID groupId, UUID userId) {
            return byGroup.getOrDefault(groupId, Map.of()).getOrDefault(userId, 0L);
        }
    }

    /** Ghi đè số dư lưu (User và GroupMember) bằng số dư suy ra từ bill UNPAID. */
    public void recalculateBalances(Set<UUID> affected) {
        DerivedBalances derived = deriveBalances(affected);
        for (var user : users.findAllById(affected)) {
            user.setBalance(derived.user(user.getId()));
            for (var member : members.findByUserId(user.getId())) {
                member.setBalance(derived.member(member.getGroup().getId(), user.getId()));
            }
        }
    }

    /** Các yêu cầu thanh toán chứa từng phần chia. */
    public Map<UUID, List<ShareLink>> linksForShares(Collection<UUID> shareIds) {
        Map<UUID, List<ShareLink>> result = new HashMap<>();
        if (shareIds.isEmpty()) return result;
        for (var chunk : chunks(new HashSet<>(shareIds))) {
            List<Object[]> rows = new ArrayList<>(requests.findLinksBySharesInCollection(chunk));
            rows.addAll(requests.findLinksByPrimaryShare(chunk));
            for (Object[] row : rows) {
                UUID shareId = (UUID) row[0];
                ShareLink link = new ShareLink((UUID) row[1], (PaymentRequestStatus) row[2]);
                var list = result.computeIfAbsent(shareId, k -> new ArrayList<>());
                if (!list.contains(link)) list.add(link);
            }
        }
        return result;
    }

    /** Ưu tiên yêu cầu đang chờ, sau đó yêu cầu đã hoàn tất. */
    public static ShareLink preferredLink(List<ShareLink> links) {
        if (links == null || links.isEmpty()) return null;
        return links.stream().filter(l -> ACTIVE.contains(l.status())).findFirst().orElse(links.get(0));
    }

    /** SQL Server giới hạn 2100 tham số mỗi câu lệnh. */
    private static List<Set<UUID>> chunks(Set<UUID> ids) {
        List<Set<UUID>> out = new ArrayList<>();
        Set<UUID> cur = new HashSet<>();
        for (UUID id : ids) {
            cur.add(id);
            if (cur.size() == 1000) { out.add(cur); cur = new HashSet<>(); }
        }
        if (!cur.isEmpty()) out.add(cur);
        return out;
    }

    private void bad(String message) { throw new AppException(message, HttpStatus.BAD_REQUEST); }

    @Transactional(readOnly = true)
    public PageResponse<AdminTransactionResponse> list(UUID groupId, String search, Boolean paid, int page, int size) {
        return list(groupId, search, paid, null, null, page, size);
    }

    /**
     * @param kind   null = tất cả, "REAL" = hóa đơn thật, "ADJUSTMENT" = giao dịch điều chỉnh/tạm
     * @param userId người trả hoặc người có phần chia
     */
    @Transactional(readOnly = true)
    public PageResponse<AdminTransactionResponse> list(UUID groupId, String search, Boolean paid, String kind,
                                                       UUID userId, int page, int size) {
        Specification<Transaction> filter = (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            if (groupId != null) conditions.add(cb.equal(root.get("group").get("id"), groupId));
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                conditions.add(cb.or(cb.like(cb.lower(root.get("title")), pattern, '\\'),
                        cb.like(cb.lower(root.get("group").get("name")), pattern, '\\'),
                        cb.like(cb.lower(root.get("payer").get("fullName")), pattern, '\\')));
            }
            if (paid != null) {
                var unpaid = query.subquery(UUID.class);
                var share = unpaid.from(TransactionSharingMember.class);
                unpaid.select(share.get("id")).where(cb.equal(share.get("transaction"), root),
                        cb.or(cb.isFalse(share.get("isPaid")), cb.isNull(share.get("isPaid"))));
                conditions.add(paid ? cb.not(cb.exists(unpaid)) : cb.exists(unpaid));
            }
            if ("ADJUSTMENT".equalsIgnoreCase(kind)) conditions.add(cb.isTrue(root.get("isAdjustment")));
            else if ("REAL".equalsIgnoreCase(kind))
                conditions.add(cb.or(cb.isFalse(root.get("isAdjustment")), cb.isNull(root.get("isAdjustment"))));
            if (userId != null) {
                var involved = query.subquery(UUID.class);
                var share = involved.from(TransactionSharingMember.class);
                involved.select(share.get("id")).where(cb.equal(share.get("transaction"), root),
                        cb.equal(share.get("user").get("id"), userId));
                conditions.add(cb.or(cb.equal(root.get("payer").get("id"), userId), cb.exists(involved)));
            }
            return cb.and(conditions.toArray(new Predicate[0]));
        };
        var results = transactions.findAll(filter, PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        if (results.isEmpty()) return PageResponse.of(results, List.of());
        var allShares = shares.findByTransactionIdIn(results.map(Transaction::getId).getContent());
        var byTransaction = allShares.stream().collect(Collectors.groupingBy(s -> s.getTransaction().getId()));
        var shareLinks = linksForShares(allShares.stream().map(TransactionSharingMember::getId).toList());
        Map<UUID, PaymentRequestStatus> relatedStatus = new HashMap<>();
        results.forEach(t -> {
            if (t.getRelatedPaymentRequestId() != null)
                requests.findById(t.getRelatedPaymentRequestId())
                        .ifPresent(pr -> relatedStatus.put(pr.getId(), pr.getStatus()));
        });
        var content = results.stream().map(t -> {
            var items = byTransaction.getOrDefault(t.getId(), List.of()).stream()
                    .sorted(Comparator.comparing(s -> s.getUser().getFullName(), Comparator.nullsLast(String::compareTo)))
                    .map(s -> {
                        ShareLink link = preferredLink(shareLinks.get(s.getId()));
                        return SharingMemberDetailResponse.builder().id(s.getId()).userId(s.getUser().getId())
                                .fullName(s.getUser().getFullName()).email(s.getUser().getEmail())
                                .shareAmount(s.getShareAmount()).isPaid(s.getIsPaid()).paidAt(s.getPaidAt())
                                .paymentRequestId(link != null ? link.paymentRequestId() : null)
                                .paymentRequestStatus(link != null ? link.status().name() : null)
                                .build();
                    }).toList();
            UUID related = t.getRelatedPaymentRequestId();
            PaymentRequestStatus status = related != null ? relatedStatus.get(related) : null;
            return new AdminTransactionResponse(t.getId(), t.getTitle(), t.getTotalAmount(),
                    t.getGroup().getId(), t.getGroup().getName(), t.getPayer().getId(), t.getPayer().getFullName(),
                    items.stream().allMatch(s -> Boolean.TRUE.equals(s.getIsPaid())),
                    Boolean.TRUE.equals(t.getIsAdjustment()), t.getAdjustmentType(), t.getCreatedAt(), items,
                    related, related == null ? null : (status != null ? status.name() : "MISSING"));
        }).toList();
        return PageResponse.of(results, content);
    }
}
