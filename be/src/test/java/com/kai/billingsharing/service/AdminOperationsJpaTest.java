package com.kai.billingsharing.service;

import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.entity.enums.Role;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.*;
import com.kai.billingsharing.security.CustomUserDetails;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class AdminOperationsJpaTest {
    private static final String WHY = "Đối soát định kỳ";

    @Autowired EntityManager em;
    @Autowired GroupRepository groups;
    @Autowired TransactionSharingMemberRepository shares;
    @Autowired TransactionRepository transactions;
    @Autowired PaymentRequestRepository requests;
    @Autowired PaymentInfoRepository paymentInfos;
    @Autowired StatementPeriodRepository periods;
    @Autowired GroupMemberRepository members;
    @Autowired UserRepository users;
    @Autowired TokenRepository tokens;
    @Autowired AdminAuditLogRepository auditLogs;
    @Autowired PlatformTransactionManager transactionManager;

    EmailOutboxService outbox;
    PaymentRequestService payments;
    ScheduledTaskService settlement;
    AdminAuditService audit;
    AdminTransactionService txService;
    AdminReconciliationService reconciliation;
    AdminPaymentRequestService adminRequests;
    AdminStatementService statements;
    AdminUserService adminUsers;
    User admin;

    @BeforeEach
    void setUp() {
        EmailService email = mock(EmailService.class);
        when(email.buildPaymentNotificationHtml(any(), any(), any(), anyLong(), any(), any(), any())).thenReturn("<html>");
        when(email.getDashboardUrl()).thenReturn("https://test.example");
        outbox = mock(EmailOutboxService.class);
        payments = new PaymentRequestService(requests, paymentInfos, shares, transactions, members, users, outbox, email);
        settlement = new ScheduledTaskService(groups, shares, requests, paymentInfos, periods, outbox, email,
                tokens, payments, Clock.systemUTC());
        audit = new AdminAuditService(auditLogs);
        txService = new AdminTransactionService(transactions, shares, requests, members, users, audit);
        reconciliation = new AdminReconciliationService(shares, transactions, requests, periods, members, users, txService, audit);
        adminRequests = new AdminPaymentRequestService(requests, transactions, shares, payments, audit, members, users, outbox, email);
        statements = new AdminStatementService(groups, periods, requests, settlement, payments, transactionManager, em, audit);
        adminUsers = new AdminUserService(users, members, paymentInfos, txService, audit);
        admin = user("Admin", 0L);
        admin.setRole(Role.ADMIN);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new CustomUserDetails(admin), null, List.of()));
    }

    @AfterEach
    void clearAuth() { SecurityContextHolder.clearContext(); }

    @Test
    void detectsBillLeftUnpaidInsideCompletedRequestAndFixesItWithoutTouchingBalances() {
        User b = user("Minh", 0L), c = user("Kai", 0L);
        Group group = group(c);
        UUID bc = invoice(group, c, b, 100L);
        TransactionSharingMember share = shares.findById(bc).orElseThrow();
        em.persist(PaymentRequest.builder().group(group).sharingMembers(new ArrayList<>(List.of(share)))
                .debtor(b).creditor(c).amount(0L).status(PaymentRequestStatus.COMPLETED).build());
        reload();

        var report = reconciliation.report();
        assertEquals(List.of("IN_COMPLETED_REQUEST"), report.shareIssues().stream().map(i -> i.type()).toList());
        // Số dư lưu = 0 (khoản đã thanh toán) nhưng bill còn UNPAID → lệch.
        assertEquals(2, report.balanceIssues().stream().filter(i -> i.groupId() == null).count());

        assertThrows(AppException.class, () -> reconciliation.markSharesPaid(List.of(bc), " "));
        assertEquals(1, reconciliation.markSharesPaid(List.of(bc), WHY));
        reload();
        var after = reconciliation.report();
        assertTrue(after.shareIssues().isEmpty());
        assertTrue(after.balanceIssues().isEmpty());
        assertEquals(0L, users.findById(b.getId()).orElseThrow().getBalance());
        assertEquals("SHARES_MARK_PAID", auditLogs.findAll().get(0).getAction());
        assertEquals(WHY, auditLogs.findAll().get(0).getReason());
    }

    @Test
    void detectsBillMissedByLastStatementAndRecalculatesBalances() {
        User a = user("Thanh", 999L), c = user("Kai", 0L);
        Group group = group(c);
        invoice(group, c, a, 70L);
        em.persist(StatementPeriod.builder().group(group).periodNumber(1)
                .snapshotJson("[]").startDate(LocalDateTime.now().minusMonths(1)).endDate(LocalDateTime.now().plusMinutes(1)).build());
        reload();

        var report = reconciliation.report();
        assertEquals(List.of("MISSED_BY_STATEMENT"), report.shareIssues().stream().map(i -> i.type()).toList());
        var changes = reconciliation.recalculate(List.of(a.getId(), c.getId()), WHY);
        assertEquals(2, changes.size());
        reload();
        assertEquals(-70L, users.findById(a.getId()).orElseThrow().getBalance());
        assertEquals(70L, users.findById(c.getId()).orElseThrow().getBalance());
        assertTrue(reconciliation.report().balanceIssues().isEmpty());
    }

    @Test
    void danglingInterimCanBeDeletedButWaitingInterimCannot() {
        User a = user("Thanh", 0L), b = user("Minh", 0L);
        Group group = group(a);
        PaymentRequest done = PaymentRequest.builder().group(group).debtor(b).creditor(a).amount(10L)
                .status(PaymentRequestStatus.COMPLETED).build();
        PaymentRequest waiting = PaymentRequest.builder().group(group).debtor(b).creditor(a).amount(10L)
                .status(PaymentRequestStatus.PENDING).build();
        em.persist(done); em.persist(waiting);
        payments.createInterimAdjustment(group, done.getId(), 30L, a, b, "Tạm treo");
        payments.createInterimAdjustment(group, waiting.getId(), 40L, a, b, "Tạm đang chờ");
        reload();

        var issues = reconciliation.report().interimIssues();
        assertEquals(1, issues.size());
        assertEquals("RELATED_COMPLETED", issues.get(0).type());
        UUID waitingTx = transactions.findByRelatedPaymentRequestId(waiting.getId()).get(0).getId();
        assertThrows(AppException.class, () -> reconciliation.deleteInterim(waitingTx, WHY));
        reconciliation.deleteInterim(issues.get(0).transactionId(), WHY);
        reload();
        assertTrue(reconciliation.report().interimIssues().isEmpty());
        assertTrue(transactions.findByRelatedPaymentRequestId(done.getId()).isEmpty());
    }

    @Test
    void cancelRemovesWholeNettingClusterAndBillsAreBilledAgain() {
        User a = user("Thanh", 0L), b = user("Minh", 0L), c = user("Kai", 0L);
        Group group = group(c);
        invoice(group, b, a, 100L); // A nợ B 100 (một bill, không tách được)
        invoice(group, c, b, 60L);  // B nợ C 60 → A trả C 60 thay, phần lẻ dùng giao dịch tạm
        reload();
        List<PaymentRequest> pending = settle(group.getId());
        assertEquals(2, pending.size());
        PaymentRequest ac = pending.stream().filter(p -> p.getCreditor().getId().equals(c.getId())).findFirst().orElseThrow();

        var detail = adminRequests.detail(ac.getId());
        assertEquals(2, detail.cancelGroup().size(), "A→C và A→B liên kết qua kế hoạch giao dịch tạm");
        assertTrue(detail.cancelBlockers().isEmpty());

        assertEquals(2, adminRequests.cancel(ac.getId(), WHY).size());
        reload();
        // Mỗi yêu cầu bị hủy báo cho cả người nợ và người nhận, khóa chống trùng theo yêu cầu + vai trò.
        verify(outbox, times(4)).recordOutbox(eq(com.kai.billingsharing.entity.enums.EmailType.PAYMENT_CANCELLED),
                anyString(), anyString(), anyString(), anyString(), isNull(), startsWith("PAYMENT_CANCELLED:"), isNull());
        verify(outbox).recordOutbox(any(), eq("Kai@test.example"), any(), any(), any(), any(),
                eq("PAYMENT_CANCELLED:" + ac.getId() + ":creditor"), any());
        assertTrue(requests.findAll().stream().allMatch(p -> p.getStatus() == PaymentRequestStatus.CANCELLED));
        assertEquals(1, adminRequests.detail(ac.getId()).shares().size(), "giữ liên kết bill B–C để tra cứu");
        assertEquals("PAYMENT_REQUEST_CANCEL", auditLogs.findAll().get(0).getAction());
        assertThrows(AppException.class, () -> adminRequests.complete(ac.getId(), WHY));
        assertThrows(AppException.class, () -> adminRequests.cancel(ac.getId(), WHY));
        // Chuyển khoản tới yêu cầu đã hủy không được tự hoàn tất.
        PaymentRequest cancelled = requests.findById(ac.getId()).orElseThrow();
        cancelled.setIdentify("SEVQR00001");
        reload();
        var payload = new com.kai.billingsharing.dto.webhook.SepayWebhookPayload();
        payload.setContent("SEVQR00001");
        payload.setTransferAmount(60L);
        payload.setTransferType("in");
        assertEquals(false, payments.processSepayWebhook(payload, null, null).get("success"));
        assertEquals(PaymentRequestStatus.CANCELLED, requests.findById(ac.getId()).orElseThrow().getStatus());
        // Bill được giải phóng: kỳ sau tạo lại đúng hai yêu cầu.
        assertEquals(2, settle(group.getId()).size());
        assertTrue(reconciliation.report().shareIssues().isEmpty());
    }

    @Test
    void adminCompletionRunsNormalFlowAndBlocksCancellingTheCluster() {
        User a = user("Thanh", -100L), b = user("Minh", 40L), c = user("Kai", 60L);
        Group group = group(c);
        invoice(group, b, a, 100L);
        invoice(group, c, b, 60L);
        reload();
        List<PaymentRequest> pending = settle(group.getId());
        PaymentRequest ab = pending.stream().filter(p -> p.getCreditor().getId().equals(b.getId())).findFirst().orElseThrow();
        PaymentRequest ac = pending.stream().filter(p -> p.getCreditor().getId().equals(c.getId())).findFirst().orElseThrow();

        adminRequests.complete(ab.getId(), WHY);
        reload();
        assertEquals(PaymentRequestStatus.COMPLETED, requests.findById(ab.getId()).orElseThrow().getStatus());
        assertEquals(1, transactions.findByRelatedPaymentRequestId(ac.getId()).size(), "giao dịch tạm chờ A→C");
        assertThrows(AppException.class, () -> adminRequests.complete(ab.getId(), WHY));

        var detail = adminRequests.detail(ac.getId());
        assertFalse(detail.cancelBlockers().isEmpty());
        assertEquals(1, detail.waitingInterims().size());
        assertThrows(AppException.class, () -> adminRequests.cancel(ac.getId(), WHY));
        assertTrue(reconciliation.report().balanceIssues().isEmpty());
    }

    @Test
    void previewDoesNotQueueStatementEmails() {
        User a = user("Thanh", -50L), c = user("Kai", 50L);
        Group group = group(c);
        invoice(group, c, a, 50L);
        reload();

        var preview = statements.preview(group.getId());
        assertEquals(1, preview.newRequests().size());
        assertEquals(50L, preview.totalAmount());
        assertEquals("Thanh", preview.newRequests().get(0).debtorName());
        verify(outbox, never()).recordOutbox(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void lockingUserIsAuditedAndAdminsCannotBeLocked() {
        User b = user("Minh", 0L);
        reload();
        assertFalse(adminUsers.setActive(b.getId(), false, WHY).isActive());
        assertThrows(AppException.class, () -> adminUsers.setActive(admin.getId(), false, WHY));
        assertEquals("USER_LOCK", auditLogs.findAll().get(0).getAction());
    }

    @Test
    void adminCanReopenCompletedNettingRequestAndCompleteAgain() {
        User a = user("Thanh", -100L), b = user("Minh", 40L), c = user("Kai", 60L);
        Group group = group(c);
        invoice(group, b, a, 100L);
        invoice(group, c, b, 60L);
        reload();
        var pending = settle(group.getId());
        for (var request : pending) adminRequests.complete(request.getId(), WHY);
        reload();
        UUID id = pending.get(0).getId();
        adminRequests.changeStatus(id, PaymentRequestStatus.PENDING, WHY);
        reload();
        assertEquals(PaymentRequestStatus.PENDING, requests.findById(id).orElseThrow().getStatus());
        assertTrue(reconciliation.report().balanceIssues().isEmpty());
        adminRequests.changeStatus(id, PaymentRequestStatus.COMPLETED, WHY);
        reload();
        assertTrue(reconciliation.report().balanceIssues().isEmpty());
        assertEquals(PaymentRequestStatus.COMPLETED, requests.findById(id).orElseThrow().getStatus());
    }

    @Test
    void emailSettingsAreLeaderOnlyAndPersistPerGroup() {
        User leader = user("Leader", 0L), member = user("Member", 0L);
        Group group = group(leader);
        var service = new GroupService(groups, members, users, requests, shares);
        assertThrows(AppException.class, () -> service.updateEmailSettings(group.getId(),
                Set.of(com.kai.billingsharing.entity.enums.EmailType.STATEMENT), new com.kai.billingsharing.security.CustomUserDetails(member)));
        service.updateEmailSettings(group.getId(), Set.of(com.kai.billingsharing.entity.enums.EmailType.STATEMENT),
                new com.kai.billingsharing.security.CustomUserDetails(leader));
        reload();
        assertFalse(groups.findById(group.getId()).orElseThrow().allowsEmail(com.kai.billingsharing.entity.enums.EmailType.STATEMENT));
        assertTrue(groups.findById(group.getId()).orElseThrow().allowsEmail(com.kai.billingsharing.entity.enums.EmailType.DEBT_REMINDER));
    }

    @Test
    void softDeleteRequiresLeaderAndSettledDebtsAndPreservesData() {
        User leader = user("Leader", 0L), member = user("Member", 0L);
        Group group = group(leader);
        UUID shareId = invoice(group, leader, member, 10L);
        var service = new GroupService(groups, members, users, requests, shares);
        var leaderDetails = new com.kai.billingsharing.security.CustomUserDetails(leader);
        assertThrows(AppException.class, () -> service.deleteGroup(group.getId(), new com.kai.billingsharing.security.CustomUserDetails(member)));
        assertThrows(AppException.class, () -> service.deleteGroup(group.getId(), leaderDetails));
        var share = shares.findById(shareId).orElseThrow();
        share.setIsPaid(true); shares.save(share);
        service.deleteGroup(group.getId(), leaderDetails);
        reload();
        assertNotNull(groups.findById(group.getId()).orElseThrow().getDeletedAt());
        assertTrue(shares.existsById(shareId));
        assertThrows(AppException.class, () -> service.getGroupDetail(group.getId(), leaderDetails));
    }

    private List<PaymentRequest> settle(UUID groupId) {
        settlement.processSummaryForGroup(groups.findById(groupId).orElseThrow(), LocalDateTime.now());
        reload();
        return requests.findByTransactionGroupIdAndStatusIn(groupId, List.of(PaymentRequestStatus.PENDING));
    }

    private void reload() { em.flush(); em.clear(); }

    private Group group(User leader) {
        Group g = Group.builder().name("Admin test").createdBy(leader).build();
        em.persist(g);
        return g;
    }

    private User user(String name, long balance) {
        User u = User.builder().fullName(name).email(name + "@test.example").isActive(true)
                .password("test").role(Role.USER).balance(balance).build();
        em.persist(u);
        return u;
    }

    private UUID invoice(Group group, User payer, User debtor, long amount) {
        Transaction t = Transaction.builder().title("Invoice").group(group).payer(payer).totalAmount(amount).build();
        em.persist(t);
        TransactionSharingMember sm = TransactionSharingMember.builder()
                .transaction(t).user(debtor).shareAmount(amount).isPaid(false).build();
        em.persist(sm);
        return sm.getId();
    }
}
