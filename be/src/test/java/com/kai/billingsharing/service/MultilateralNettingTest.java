package com.kai.billingsharing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kai.billingsharing.dto.response.PaymentRequestBreakdownResponse;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.EmailType;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.entity.enums.Role;
import com.kai.billingsharing.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MultilateralNettingTest {

    @Mock
    private GroupRepository groupRepository;
    @Mock
    private TransactionSharingMemberRepository sharingMemberRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private PaymentRequestRepository paymentRequestRepository;
    @Mock
    private PaymentInfoRepository paymentInfoRepository;
    @Mock
    private StatementPeriodRepository statementPeriodRepository;
    @Mock
    private EmailOutboxService emailOutboxService;
    @Mock
    private EmailService emailService;
    @Mock
    private TokenRepository tokenRepository;
    @Mock
    private PaymentRequestService mockPaymentRequestService;
    @Mock
    private GroupMemberRepository groupMemberRepository;
    @Mock
    private UserRepository userRepository;

    private ScheduledTaskService scheduledTaskService;
    private PaymentRequestService realPaymentRequestService;

    private User userA;
    private User userB;
    private User userC;
    private Group group;
    private ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        userA = User.builder().id(UUID.randomUUID()).email("a@test.com").fullName("User A").role(Role.USER).balance(-110_000L).build();
        userB = User.builder().id(UUID.randomUUID()).email("b@test.com").fullName("User B").role(Role.USER).balance(-40_000L).build();
        userC = User.builder().id(UUID.randomUUID()).email("c@test.com").fullName("User C").role(Role.USER).balance(150_000L).build();

        group = Group.builder().id(UUID.randomUUID()).name("Nhóm Test").createdAt(LocalDateTime.now().minusDays(30)).build();

        realPaymentRequestService = new PaymentRequestService(
                paymentRequestRepository,
                paymentInfoRepository,
                sharingMemberRepository,
                transactionRepository,
                groupMemberRepository,
                userRepository,
                emailOutboxService,
                emailService
        );

        scheduledTaskService = new ScheduledTaskService(
                groupRepository,
                sharingMemberRepository,
                paymentRequestRepository,
                paymentInfoRepository,
                statementPeriodRepository,
                emailOutboxService,
                emailService,
                tokenRepository,
                realPaymentRequestService,
                Clock.systemDefaultZone()
        );
    }

    @Test
    @DisplayName("Cấn trừ đa phương: A nợ C 100k, B nợ C 50k, A nợ B 10k -> A nợ C 110k, B nợ C 40k")
    void testMultilateralNettingCalculation() throws Exception {
        // Giao dịch 1: C chi cho A (100k)
        Transaction tx1 = Transaction.builder().id(UUID.randomUUID()).title("C chi tiền A").payer(userC).group(group).totalAmount(100_000L).build();
        TransactionSharingMember share1 = TransactionSharingMember.builder().id(UUID.randomUUID()).transaction(tx1).user(userA).shareAmount(100_000L).isPaid(false).build();

        // Giao dịch 2: C chi cho B (50k)
        Transaction tx2 = Transaction.builder().id(UUID.randomUUID()).title("C chi tiền B").payer(userC).group(group).totalAmount(50_000L).build();
        TransactionSharingMember share2 = TransactionSharingMember.builder().id(UUID.randomUUID()).transaction(tx2).user(userB).shareAmount(50_000L).isPaid(false).build();

        // Giao dịch 3: B chi cho A (10k)
        Transaction tx3 = Transaction.builder().id(UUID.randomUUID()).title("B chi tiền A").payer(userB).group(group).totalAmount(10_000L).build();
        TransactionSharingMember share3 = TransactionSharingMember.builder().id(UUID.randomUUID()).transaction(tx3).user(userA).shareAmount(10_000L).isPaid(false).build();

        when(sharingMemberRepository.findByTransactionGroupIdAndIsPaidFalse(group.getId()))
                .thenReturn(List.of(share1, share2, share3));
        when(statementPeriodRepository.findTopByGroupIdOrderByEndDateDesc(group.getId()))
                .thenReturn(Optional.empty());

        Map<UUID, PaymentRequest> savedMap = new LinkedHashMap<>();
        when(paymentRequestRepository.save(any(PaymentRequest.class))).thenAnswer(invocation -> {
            PaymentRequest pr = invocation.getArgument(0);
            if (pr.getId() == null) {
                pr.setId(UUID.randomUUID());
            }
            savedMap.put(pr.getId(), pr);
            return pr;
        });
        when(paymentRequestRepository.findByTransactionGroupIdAndStatusIn(eq(group.getId()), anyList()))
                .thenAnswer(invocation -> new ArrayList<>(savedMap.values()));
        lenient().when(emailService.getDashboardUrl()).thenReturn("https://test.com");

        // Chạy tất toán
        scheduledTaskService.processSummaryForGroup(group, LocalDateTime.now());

        // Kiểm tra: Phải tạo chính xác 2 PaymentRequest (A->C và B->C), không tạo A->B!
        assertEquals(2, savedMap.size());

        List<PaymentRequest> savedRequests = new ArrayList<>(savedMap.values());
        PaymentRequest prA = savedRequests.stream().filter(pr -> pr.getDebtor().getId().equals(userA.getId())).findFirst().orElseThrow();
        PaymentRequest prB = savedRequests.stream().filter(pr -> pr.getDebtor().getId().equals(userB.getId())).findFirst().orElseThrow();

        // Kiểm tra PR của A: nợ C 110k
        assertEquals(userC.getId(), prA.getCreditor().getId());
        assertEquals(110_000L, prA.getAmount());
        PaymentRequestBreakdownResponse brA = realPaymentRequestService.parseBreakdownJson(prA.getBreakdownJson());
        assertNotNull(brA);
        assertEquals(10_000L, brA.getTransferredDebtAmount());
        assertEquals(userB.getFullName(), brA.getTransferredDebtorName());
        // Bill B–C 50k không khớp nguyên 10k: kế hoạch giao dịch tạm "C nợ B 10k" khi A trả trước.
        assertEquals(1, brA.getInterimPlans().size());
        assertEquals(prB.getId(), brA.getInterimPlans().get(0).getCounterpartPaymentRequestId());
        assertEquals(10_000L, brA.getInterimPlans().get(0).getAmount());
        assertEquals(userB.getId(), brA.getInterimPlans().get(0).getPayerId());
        assertEquals(userC.getId(), brA.getInterimPlans().get(0).getDebtorId());
        assertNull(brA.getNettingDetailNote());
        assertTrue(brA.getFormula().contains("100.000") && brA.getFormula().contains("10.000") && brA.getFormula().contains("110.000"));

        // Kiểm tra PR của B: nợ C 40k
        assertEquals(userC.getId(), prB.getCreditor().getId());
        assertEquals(40_000L, prB.getAmount());
        PaymentRequestBreakdownResponse brB = realPaymentRequestService.parseBreakdownJson(prB.getBreakdownJson());
        assertNotNull(brB);
        assertEquals(10_000L, brB.getOffsetCreditAmount());
        assertEquals(userA.getFullName(), brB.getTransferredDebtorName());
        // B trả trước: "B nợ C 10k" chờ A trả C.
        assertEquals(1, brB.getInterimPlans().size());
        assertEquals(prA.getId(), brB.getInterimPlans().get(0).getCounterpartPaymentRequestId());
        assertEquals(userC.getId(), brB.getInterimPlans().get(0).getPayerId());
        assertEquals(userB.getId(), brB.getInterimPlans().get(0).getDebtorId());
        assertEquals("Đã cấn trừ khoản nợ của " + userA.getFullName() + ": -10.000đ", brB.getNettingDetailNote());
        assertTrue(brB.getFormula().contains("50.000") && brB.getFormula().contains("10.000") && brB.getFormula().contains("40.000"));

        // Kiểm tra gửi Email Outbox: Có cả người nợ (A, B) và người nhận (C)
        ArgumentCaptor<String> businessKeyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> recipientEmailCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailOutboxService, times(3)).recordOutbox(
                eq(EmailType.STATEMENT),
                recipientEmailCaptor.capture(),
                any(),
                any(),
                any(),
                any(),
                businessKeyCaptor.capture(),
                any()
        );

        List<String> emails = recipientEmailCaptor.getAllValues();
        assertTrue(emails.contains(userA.getEmail()));
        assertTrue(emails.contains(userB.getEmail()));
        assertTrue(emails.contains(userC.getEmail()));

        List<String> bKeys = businessKeyCaptor.getAllValues();
        assertTrue(bKeys.contains("STATEMENT:" + group.getId() + ":" + userA.getId() + ":1"));
        assertTrue(bKeys.contains("STATEMENT:" + group.getId() + ":" + userB.getId() + ":1"));
        assertTrue(bKeys.contains("STATEMENT_CREDIT:" + group.getId() + ":" + userC.getId() + ":1"));
    }

    @Test
    @DisplayName("Repro 100/500/500: A trả 600 và B trả 400 phải đóng cả ba phần chia")
    void reproduce100_500_500BothPaymentsCloseAllShares() throws Exception {
        Transaction txAB = Transaction.builder().id(UUID.randomUUID()).title("B chi cho A").payer(userB).group(group).totalAmount(100_000L).build();
        TransactionSharingMember shareAB = TransactionSharingMember.builder().id(UUID.randomUUID()).transaction(txAB).user(userA).shareAmount(100_000L).isPaid(false).build();
        Transaction txAC = Transaction.builder().id(UUID.randomUUID()).title("C chi cho A").payer(userC).group(group).totalAmount(500_000L).build();
        TransactionSharingMember shareAC = TransactionSharingMember.builder().id(UUID.randomUUID()).transaction(txAC).user(userA).shareAmount(500_000L).isPaid(false).build();
        Transaction txBC = Transaction.builder().id(UUID.randomUUID()).title("C chi cho B").payer(userC).group(group).totalAmount(500_000L).build();
        TransactionSharingMember shareBC = TransactionSharingMember.builder().id(UUID.randomUUID()).transaction(txBC).user(userB).shareAmount(500_000L).isPaid(false).build();

        when(sharingMemberRepository.findByTransactionGroupIdAndIsPaidFalse(group.getId())).thenReturn(List.of(shareAB, shareAC, shareBC));
        when(statementPeriodRepository.findTopByGroupIdOrderByEndDateDesc(group.getId())).thenReturn(Optional.empty());
        Map<UUID, PaymentRequest> saved = new LinkedHashMap<>();
        when(paymentRequestRepository.save(any(PaymentRequest.class))).thenAnswer(invocation -> {
            PaymentRequest pr = invocation.getArgument(0);
            if (pr.getId() == null) pr.setId(UUID.randomUUID());
            saved.put(pr.getId(), pr);
            return pr;
        });
        when(paymentRequestRepository.findByTransactionGroupIdAndStatusIn(eq(group.getId()), anyList()))
                .thenAnswer(invocation -> new ArrayList<>(saved.values()));
        lenient().when(emailService.getDashboardUrl()).thenReturn("https://test.com");

        scheduledTaskService.processSummaryForGroup(group, LocalDateTime.now());

        assertEquals(2, saved.size());
        PaymentRequest prA = saved.values().stream().filter(pr -> pr.getDebtor().equals(userA)).findFirst().orElseThrow();
        PaymentRequest prB = saved.values().stream().filter(pr -> pr.getDebtor().equals(userB)).findFirst().orElseThrow();
        assertEquals(600_000L, prA.getAmount());
        assertEquals(400_000L, prB.getAmount());
        assertEquals(List.of(shareAC, shareAB), prA.getSharingMembers());
        assertEquals(List.of(shareBC), prB.getSharingMembers());

        // A thanh toán trước: A-B và A-C phải được đóng; hệ thống tạo điều chỉnh 100k cho B-C.
        when(paymentRequestRepository.findById(prB.getId())).thenReturn(Optional.of(prB));
        when(userRepository.findById(userB.getId())).thenReturn(Optional.of(userB));
        when(userRepository.findById(userC.getId())).thenReturn(Optional.of(userC));
        when(groupMemberRepository.findByGroupIdAndUserId(any(), any())).thenReturn(Optional.empty());
        when(transactionRepository.save(any(Transaction.class))).thenAnswer(i -> {
            Transaction tx = i.getArgument(0);
            if (tx.getId() == null) tx.setId(UUID.randomUUID());
            return tx;
        });
        realPaymentRequestService.completePaymentInternal(prA, "MANUAL");
        ArgumentCaptor<Transaction> interim = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(interim.capture());
        assertEquals(userB, interim.getValue().getPayer());
        assertEquals(100_000L, interim.getValue().getTotalAmount());
        assertEquals(prB.getId(), interim.getValue().getRelatedPaymentRequestId());
        assertTrue(shareAB.getIsPaid(), "A-B phải PAID sau khi A trả 600");
        assertTrue(shareAC.getIsPaid(), "A-C phải PAID sau khi A trả 600");
        assertEquals(PaymentRequestStatus.COMPLETED, prA.getStatus());

        when(transactionRepository.findByRelatedPaymentRequestId(prB.getId())).thenReturn(List.of());
        realPaymentRequestService.completePaymentInternal(prB, "MANUAL");
        assertTrue(shareBC.getIsPaid(), "B-C phải PAID sau khi B trả 400");
        assertEquals(PaymentRequestStatus.COMPLETED, prB.getStatus());
    }
}
