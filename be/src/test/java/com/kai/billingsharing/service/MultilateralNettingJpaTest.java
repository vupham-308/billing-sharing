package com.kai.billingsharing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.entity.enums.Role;
import com.kai.billingsharing.repository.*;
import com.kai.billingsharing.security.CustomUserDetails;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false"
})
class MultilateralNettingJpaTest {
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

    @ParameterizedTest(name = "A pays first={0}, reverse debt={1}")
    @CsvSource({"true,0", "false,0", "true,51807", "false,51807"})
    void closesBothDirectionsAfterReload(boolean aPaysFirst, long reverseDebt) {
        EmailService email = mock(EmailService.class);
        when(email.getDashboardUrl()).thenReturn("https://test.example");
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        PaymentRequestService payments = new PaymentRequestService(requests, paymentInfos,
                shares, transactions, members, users, outbox, email);
        ScheduledTaskService settlement = new ScheduledTaskService(groups, shares, requests,
                paymentInfos, periods, outbox, email, tokens, payments, Clock.systemUTC());

        User a = user("Thanh", -600000L);
        User b = user("Minh", -400000L);
        User c = user("Kai", 1000000L);
        UUID aId = a.getId(), bId = b.getId(), cId = c.getId();
        Group group = Group.builder().name("Netting test").createdBy(c).build();
        em.persist(group);
        UUID groupId = group.getId();
        UUID ab = invoice(group, b, a, 100000L + reverseDebt);
        UUID ac = invoice(group, c, a, 500000L);
        UUID bc = invoice(group, c, b, 500000L);
        // The three unpaid Minh -> Thanh rows from the screenshot.
        List<UUID> reverse = reverseDebt == 0 ? List.of() : List.of(
                invoice(group, a, b, 7000L), invoice(group, a, b, 6807L),
                invoice(group, a, b, 38000L));
        reload();

        settlement.processSummaryForGroup(groups.findById(groupId).orElseThrow(), LocalDateTime.now());
        reload();
        List<PaymentRequest> pending = requests.findByTransactionGroupIdAndStatusIn(
                groupId, List.of(PaymentRequestStatus.PENDING));
        assertEquals(2, pending.size());
        PaymentRequest prA = pending.stream().filter(p -> p.getDebtor().getId().equals(aId)).findFirst().orElseThrow();
        PaymentRequest prB = pending.stream().filter(p -> p.getDebtor().getId().equals(bId)).findFirst().orElseThrow();
        UUID prAId = prA.getId(), prBId = prB.getId();
        assertEquals(600000L, prA.getAmount());
        assertEquals(400000L, prB.getAmount());
        Set<UUID> attached = prA.getSharingMembers().stream().map(TransactionSharingMember::getId).collect(Collectors.toSet());
        assertTrue(attached.contains(ab));
        assertTrue(attached.containsAll(reverse), "Reverse-direction netted shares must survive DB reload");
        assertFalse(shares.findById(ab).orElseThrow().getIsPaid());

        UUID first = aPaysFirst ? prAId : prBId;
        UUID second = aPaysFirst ? prBId : prAId;
        complete(payments, first, cId);
        assertEquals(aPaysFirst, shares.findById(ab).orElseThrow().getIsPaid());
        for (UUID id : reverse) assertEquals(aPaysFirst, shares.findById(id).orElseThrow().getIsPaid());
        List<Transaction> interim = transactions.findByRelatedPaymentRequestId(second);
        assertEquals(1, interim.size());
        assertEquals(aPaysFirst ? bId : cId, interim.get(0).getPayer().getId());
        assertEquals(100000L, interim.get(0).getTotalAmount());
        assertEquals(aPaysFirst ? cId : bId,
                shares.findByTransactionId(interim.get(0).getId()).get(0).getUser().getId());

        complete(payments, second, cId);
        assertEquals(PaymentRequestStatus.COMPLETED, requests.findById(prAId).orElseThrow().getStatus());
        assertEquals(PaymentRequestStatus.COMPLETED, requests.findById(prBId).orElseThrow().getStatus());
        assertTrue(transactions.findByRelatedPaymentRequestId(second).isEmpty());
        for (UUID id : List.of(ab, ac, bc)) assertPaid(id);
        for (UUID id : reverse) assertPaid(id);
        for (UUID id : List.of(aId, bId, cId)) assertEquals(0L, users.findById(id).orElseThrow().getBalance());
        assertTrue(shares.findByTransactionGroupIdAndIsPaidFalse(groupId).isEmpty());

        GroupMemberRepository access = mock(GroupMemberRepository.class);
        when(access.existsByGroupIdAndUserId(eq(groupId), any(UUID.class))).thenReturn(true);
        TransactionService detail = new TransactionService(transactions, shares, groups, access, users);
        var allIds = new java.util.ArrayList<>(List.of(ab, ac, bc));
        allIds.addAll(reverse);
        for (UUID id : allIds) {
            TransactionSharingMember sm = shares.findById(id).orElseThrow();
            var response = detail.getTransactionDetail(sm.getTransaction().getId(),
                    new CustomUserDetails(users.findById(sm.getUser().getId()).orElseThrow()));
            assertTrue(response.getMyShare().getIsPaid());
            assertEquals("PAID", response.getStatus());
        }
    }

    private PaymentRequestService payments;
    private ScheduledTaskService settlement;

    private void services() {
        EmailService email = mock(EmailService.class);
        when(email.getDashboardUrl()).thenReturn("https://test.example");
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        payments = new PaymentRequestService(requests, paymentInfos, shares, transactions, members, users, outbox, email);
        settlement = new ScheduledTaskService(groups, shares, requests, paymentInfos, periods, outbox, email,
                tokens, payments, Clock.systemUTC());
    }

    private List<PaymentRequest> settle(UUID groupId, LocalDateTime at) {
        settlement.processSummaryForGroup(groups.findById(groupId).orElseThrow(), at);
        reload();
        return requests.findByTransactionGroupIdAndStatusIn(groupId, List.of(PaymentRequestStatus.PENDING));
    }

    @Test
    void statementAndQrIncludeTransferCodeOnlyForCreditorsWithSepay() throws Exception {
        EmailService email = mock(EmailService.class);
        when(email.getDashboardUrl()).thenReturn("https://test.example");
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        payments = new PaymentRequestService(requests, paymentInfos, shares, transactions, members, users, outbox, email);
        settlement = new ScheduledTaskService(groups, shares, requests, paymentInfos, periods, outbox, email,
                tokens, payments, Clock.systemUTC());

        User debtor = user("Debtor", -60000L);
        User sepayCreditor = user("Sepay", 10000L);
        User manualCreditor = user("Manual", 20000L);
        User creditorWithoutBank = user("NoBank", 30000L);
        paymentInfos.save(PaymentInfo.builder().user(debtor).bankCode("TCB").accountNumber("100")
                .accountHolderName("Đỗ An").sepayApiKey("debtor-key").build());
        paymentInfos.save(PaymentInfo.builder().user(sepayCreditor).bankCode("TCB").accountNumber("101")
                .accountHolderName("SEPAY").sepayApiKey("creditor-key").build());
        paymentInfos.save(PaymentInfo.builder().user(manualCreditor).bankCode("TCB").accountNumber("102")
                .accountHolderName("MANUAL").sepayApiKey(" ").build());
        Group group = groups.save(Group.builder().name("Statement").createdBy(debtor).build());
        invoice(group, sepayCreditor, debtor, 10000L);
        invoice(group, manualCreditor, debtor, 20000L);
        invoice(group, creditorWithoutBank, debtor, 30000L);
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        PaymentRequest sepay = request(pending, debtor.getId(), sepayCreditor.getId());
        PaymentRequest manual = request(pending, debtor.getId(), manualCreditor.getId());
        String sepayDescription = sepay.getIdentify() + " DO AN chuyen tien";
        assertTrue(sepay.getIdentify().matches("SEVQR\\d{5}"));
        assertEquals(sepayDescription, sepay.getNote());
        assertEquals("DO AN chuyen tien", manual.getNote());
        assertEquals("DO AN chuyen tien", request(pending, debtor.getId(), creditorWithoutBank.getId()).getNote());

        var mapper = new ObjectMapper();
        var snapshot = mapper.readTree(periods.findByGroupIdOrderByPeriodNumberDesc(group.getId()).get(0).getSnapshotJson());
        assertEquals(3, snapshot.path("items").size());
        for (var item : snapshot.path("items")) {
            boolean hasSepay = item.path("creditorId").asText().equals(sepayCreditor.getId().toString());
            assertEquals(hasSepay ? sepayDescription : "DO AN chuyen tien", item.path("description").asText());
            assertEquals(hasSepay ? sepay.getIdentify() : null, item.path("identify").textValue());
        }
        var emailRows = ArgumentCaptor.forClass(String.class);
        verify(email).buildStatementHtml(eq(debtor.getFullName()), eq(group.getName()), anyString(), eq(60000L),
                emailRows.capture(), anyString(), anyString());
        assertTrue(emailRows.getValue().contains("acc=101&bank=TCB&amount=10000&des=" + sepay.getIdentify() + "+DO+AN+chuyen+tien"));
        assertTrue(emailRows.getValue().contains("acc=102&bank=TCB&amount=20000&des=DO+AN+chuyen+tien"));

        // A request created before this rule may still carry a code in its saved note.
        manual.setNote(manual.getIdentify() + " DO AN chuyen tien");
        reload();
        var currentUser = new CustomUserDetails(debtor);
        var manualDetail = payments.getPaymentRequestDetail(manual.getId(), currentUser);
        assertNull(manualDetail.getIdentify());
        assertEquals("DO AN chuyen tien", manualDetail.getNote());
        var manualQr = payments.getPaymentQr(manual.getId(), currentUser);
        assertNull(manualQr.getIdentify());
        assertEquals("DO AN chuyen tien", manualQr.getDescription());
        assertTrue(manualQr.getQrUrl().contains("&des=DO+AN+chuyen+tien"));
        assertEquals(sepayDescription, payments.getPaymentQr(sepay.getId(), currentUser).getDescription());
    }

    private PaymentRequest request(List<PaymentRequest> pending, UUID debtorId, UUID creditorId) {
        return pending.stream().filter(p -> p.getDebtor().getId().equals(debtorId)
                && p.getCreditor().getId().equals(creditorId)).findFirst().orElseThrow();
    }

    private boolean paid(UUID shareId) {
        return shares.findById(shareId).orElseThrow().getIsPaid();
    }

    private void assertSettled(UUID groupId, List<UUID> userIds) {
        assertTrue(shares.findByTransactionGroupIdAndIsPaidFalse(groupId).isEmpty());
        for (UUID id : userIds) assertEquals(0L, users.findById(id).orElseThrow().getBalance());
        // Chốt sao kê kỳ sau không được sinh lại nợ đã trả.
        assertTrue(settle(groupId, LocalDateTime.now().plusMonths(1)).isEmpty());
    }

    @org.junit.jupiter.api.Test
    void bcFullyOffsetClosesBcSharesWhenAPaysC() {
        services();
        User a = user("A", -500000L), b = user("B", 0L), c = user("C", 500000L);
        Group group = Group.builder().name("bc-zero").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 500000L);
        UUID bc = invoice(group, c, b, 500000L);
        UUID cb = invoice(group, b, c, 20000L); // chiều ngược C nợ B
        UUID bcExtra = invoice(group, c, b, 20000L);
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        assertEquals(1, pending.size());
        PaymentRequest prA = request(pending, a.getId(), c.getId());
        assertEquals(500000L, prA.getAmount());

        complete(payments, prA.getId(), c.getId());
        for (UUID id : List.of(ab, bc, cb, bcExtra)) assertPaid(id);
        assertSettled(group.getId(), List.of(a.getId(), b.getId(), c.getId()));
    }

    @ParameterizedTest(name = "A pays C first={0}")
    @CsvSource({"true", "false"})
    void partialTransferMovesExactlyMatchingBillToReplacementPayment(boolean aPaysCFirst) {
        services();
        User a = user("A", -500000L), b = user("B", 300000L), c = user("C", 200000L);
        Group group = Group.builder().name("partial-exact").createdBy(c).build();
        em.persist(group);
        UUID ab1 = invoice(group, b, a, 300000L);
        UUID ab2 = invoice(group, b, a, 200000L);
        UUID bc = invoice(group, c, b, 200000L);
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        assertEquals(2, pending.size());
        PaymentRequest prAC = request(pending, a.getId(), c.getId());
        PaymentRequest prAB = request(pending, a.getId(), b.getId());
        assertEquals(200000L, prAC.getAmount());
        assertEquals(300000L, prAB.getAmount());
        assertEquals(Set.of(ab2, bc), ids(prAC));
        assertEquals(Set.of(ab1), ids(prAB));
        UUID prACId = prAC.getId(), prABId = prAB.getId();

        if (aPaysCFirst) {
            complete(payments, prACId, c.getId());
            assertFalse(paid(ab1), "A vẫn còn nợ B 300.000đ");
            assertPaid(ab2);
            assertPaid(bc);
        } else {
            complete(payments, prABId, b.getId());
            assertPaid(ab1);
            assertFalse(paid(ab2), "Bill 200.000đ đi theo yêu cầu A→C");
            assertFalse(paid(bc));
        }
        // Bill khớp đúng số tiền chuyển: không cần giao dịch tạm.
        assertTrue(transactions.findByRelatedPaymentRequestId(prACId).isEmpty());
        assertTrue(transactions.findByRelatedPaymentRequestId(prABId).isEmpty());
        assertDerivedBalances(a, b, c);

        if (aPaysCFirst) complete(payments, prABId, b.getId());
        else complete(payments, prACId, c.getId());
        for (UUID id : List.of(ab1, ab2, bc)) assertPaid(id);
        assertSettled(group.getId(), List.of(a.getId(), b.getId(), c.getId()));
    }

    @ParameterizedTest(name = "A pays C first={0}")
    @CsvSource({"true", "false"})
    void partialTransferRemainderUsesInterimAdjustmentUntilOtherPaymentCompletes(boolean aPaysCFirst) {
        services();
        User a = user("A", -500000L), b = user("B", 300000L), c = user("C", 200000L);
        Group group = Group.builder().name("partial-remainder").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 500000L);
        UUID bc = invoice(group, c, b, 200000L);
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        assertEquals(2, pending.size());
        PaymentRequest prAC = request(pending, a.getId(), c.getId());
        PaymentRequest prAB = request(pending, a.getId(), b.getId());
        assertEquals(200000L, prAC.getAmount());
        assertEquals(300000L, prAB.getAmount());
        assertEquals(Set.of(bc), ids(prAC));
        assertEquals(Set.of(ab), ids(prAB));
        assertTrue(payments.parseBreakdownJson(prAB.getBreakdownJson()).getFormula().contains("Chuyển sang trả C"));
        UUID prACId = prAC.getId(), prABId = prAB.getId();

        UUID waitingFor;
        if (aPaysCFirst) {
            complete(payments, prACId, c.getId());
            assertFalse(paid(ab));
            assertPaid(bc);
            waitingFor = prABId;
        } else {
            complete(payments, prABId, b.getId());
            assertPaid(ab);
            assertFalse(paid(bc));
            waitingFor = prACId;
        }
        List<Transaction> interim = transactions.findByRelatedPaymentRequestId(waitingFor);
        assertEquals(1, interim.size());
        assertTrue(interim.get(0).getIsAdjustment());
        assertEquals(200000L, interim.get(0).getTotalAmount());
        // A trả C trước: "B nợ A 200"; A trả B trước: "A nợ B 200".
        assertEquals(aPaysCFirst ? a.getId() : b.getId(), interim.get(0).getPayer().getId());
        assertEquals(aPaysCFirst ? b.getId() : a.getId(),
                shares.findByTransactionId(interim.get(0).getId()).get(0).getUser().getId());
        assertDerivedBalances(a, b, c);

        if (aPaysCFirst) complete(payments, prABId, b.getId());
        else complete(payments, prACId, c.getId());
        assertTrue(transactions.findByRelatedPaymentRequestId(waitingFor).isEmpty());
        for (UUID id : List.of(ab, bc)) assertPaid(id);
        assertSettled(group.getId(), List.of(a.getId(), b.getId(), c.getId()));
    }

    @org.junit.jupiter.api.Test
    void breakdownListsBillsBehindPassThroughDebts() {
        services();
        User a = user("A", -150000L), b = user("B", -250000L), c = user("C", 400000L);
        Group group = Group.builder().name("pass-through-items").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 150000L); // A nợ B 150
        UUID bc = invoice(group, c, b, 400000L); // B nợ C 400, không có bill nào vừa 150
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        PaymentRequest prBC = request(pending, b.getId(), c.getId());
        PaymentRequest prAC = request(pending, a.getId(), c.getId());
        assertEquals(250000L, prBC.getAmount());
        assertEquals(150000L, prAC.getAmount());

        // B→C: "A nợ B, chuyển thẳng cho C" kèm hóa đơn A–B.
        var bcBreakdown = payments.parseBreakdownJson(prBC.getBreakdownJson());
        assertEquals(150000L, bcBreakdown.getOffsetCreditAmount());
        assertEquals(1, bcBreakdown.getOffsetSources().size());
        var offset = bcBreakdown.getOffsetSources().get(0);
        assertEquals("A", offset.getPersonName());
        assertEquals("B", offset.getCounterpartName());
        assertEquals(150000L, offset.getAmount());
        assertEquals(150000L, offset.getDebtTotal());
        assertEquals(shares.findById(ab).orElseThrow().getTransaction().getId(), offset.getItems().get(0).getTransactionId());

        // A→C: "A trả thay khoản B nợ C" kèm hóa đơn B–C; chỉ lấy 150 trong 400.
        var acBreakdown = payments.parseBreakdownJson(prAC.getBreakdownJson());
        assertEquals(150000L, acBreakdown.getTransferredDebtAmount());
        var transfer = acBreakdown.getTransferSources().get(0);
        assertEquals("B", transfer.getPersonName());
        assertEquals("C", transfer.getCounterpartName());
        assertEquals(150000L, transfer.getAmount());
        assertEquals(400000L, transfer.getDebtTotal());
        assertEquals(shares.findById(bc).orElseThrow().getTransaction().getId(), transfer.getItems().get(0).getTransactionId());
        // Kiểm tra debtorSource (A đang nợ B bao nhiêu trước khi cấn trừ sang B→C)
        var debtorSource = transfer.getDebtorSource();
        assertNotNull(debtorSource);
        assertEquals("A", debtorSource.getPersonName());
        assertEquals("B", debtorSource.getCounterpartName());
        assertEquals(150000L, debtorSource.getAmount());
        assertEquals(150000L, debtorSource.getDebtTotal());
        assertEquals(shares.findById(ab).orElseThrow().getTransaction().getId(), debtorSource.getItems().get(0).getTransactionId());
    }

    @org.junit.jupiter.api.Test
    void debtorSourceKeepsFullTransferredAmountWhenOffsetUsesOnlyRemainder() {
        services();
        User a = user("Hưng", -537062L), b = user("Kai", -238377L), c = user("Lý", 775439L);
        Group group = Group.builder().name("source-snapshot-remainder").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 600000L);
        UUID ba = invoice(group, a, b, 62938L);
        UUID bcSmall = invoice(group, c, b, 100000L);
        UUID bcLarge = invoice(group, c, b, 800000L);
        UUID cb = invoice(group, b, c, 124561L);
        reload();
        var pending = settle(group.getId(), LocalDateTime.now());
        var ac = payments.parseBreakdownJson(request(pending, a.getId(), c.getId()).getBreakdownJson());
        var bc = payments.parseBreakdownJson(request(pending, b.getId(), c.getId()).getBreakdownJson());
        var source = ac.getTransferSources().get(0);
        assertEquals(537062L, source.getAmount());
        assertEquals(775439L, source.getDebtTotal());
        assertEquals(3, source.getItems().size());
        var debtorSource = source.getDebtorSource();
        assertNotNull(debtorSource);
        assertEquals("Hưng", debtorSource.getPersonName());
        assertEquals("Kai", debtorSource.getCounterpartName());
        assertEquals(537062L, debtorSource.getAmount());
        assertEquals(537062L, debtorSource.getDebtTotal());
        assertEquals(2, debtorSource.getItems().size());
        assertTrue(debtorSource.getItems().stream().anyMatch(i -> Boolean.TRUE.equals(i.getIsNetted())));
        assertEquals(775439L, bc.getOriginalDebtSource().getDebtTotal());
        assertEquals(3, bc.getOriginalDebtSource().getItems().size());
        assertEquals(537062L, bc.getFullOffsetSources().get(0).getAmount());
        assertEquals(437062L, bc.getOffsetSources().get(0).getAmount());
        assertEquals(537062L, bc.getOffsetSources().get(0).getDebtTotal());
        var expectedAb = Set.of(shares.findById(ab).orElseThrow().getTransaction().getId(), shares.findById(ba).orElseThrow().getTransaction().getId());
        assertEquals(expectedAb, debtorSource.getItems().stream().map(i -> i.getTransactionId()).collect(Collectors.toSet()));
        var expectedBc = Set.of(shares.findById(bcSmall).orElseThrow().getTransaction().getId(), shares.findById(bcLarge).orElseThrow().getTransaction().getId(), shares.findById(cb).orElseThrow().getTransaction().getId());
        assertEquals(expectedBc, source.getItems().stream().map(i -> i.getTransactionId()).collect(Collectors.toSet()));
        // Các kỳ cũ không có debtorSource vẫn phải đọc được bằng DTO mới.
        var legacy = payments.parseBreakdownJson("{\"netAmount\":537062,\"transferSources\":[{\"personName\":\"Kai\",\"amount\":537062,\"debtTotal\":775439}]}");
        assertNotNull(legacy);
        assertNull(legacy.getTransferSources().get(0).getDebtorSource());
    }

    @org.junit.jupiter.api.Test
    void bcRemainderMovesExactlyMatchingBcBillWithoutInterim() {
        services();
        User a = user("A", -600000L), b = user("B", -400000L), c = user("C", 1000000L);
        Group group = Group.builder().name("bc-exact").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 100000L);
        UUID ac = invoice(group, c, a, 500000L);
        UUID bc100 = invoice(group, c, b, 100000L);
        UUID bc400 = invoice(group, c, b, 400000L);
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        PaymentRequest prA = request(pending, a.getId(), c.getId());
        PaymentRequest prB = request(pending, b.getId(), c.getId());
        assertEquals(600000L, prA.getAmount());
        assertEquals(400000L, prB.getAmount());
        assertEquals(Set.of(ab, ac, bc100), ids(prA));
        assertEquals(Set.of(bc400), ids(prB));
        UUID prBId = prB.getId();

        complete(payments, prA.getId(), c.getId());
        for (UUID id : List.of(ab, ac, bc100)) assertPaid(id);
        assertFalse(paid(bc400));
        assertTrue(transactions.findByRelatedPaymentRequestId(prBId).isEmpty(), "Bill khớp đúng: không cần giao dịch tạm");
        assertDerivedBalances(a, b, c);

        complete(payments, prBId, c.getId());
        assertSettled(group.getId(), List.of(a.getId(), b.getId(), c.getId()));
    }

    @ParameterizedTest(name = "A pays first={0}")
    @CsvSource({"true", "false"})
    void debtTransferredFromTwoPeopleCreatesOneInterimPerPerson(boolean aPaysFirst) {
        services();
        User a = user("A", -150000L), b1 = user("B1", -100000L), b2 = user("B2", -150000L), c = user("C", 400000L);
        Group group = Group.builder().name("multi").createdBy(c).build();
        em.persist(group);
        invoice(group, b1, a, 100000L);
        invoice(group, b2, a, 50000L);
        invoice(group, c, b1, 200000L);
        invoice(group, c, b2, 200000L);
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        assertEquals(3, pending.size());
        PaymentRequest prA = request(pending, a.getId(), c.getId());
        PaymentRequest prB1 = request(pending, b1.getId(), c.getId());
        PaymentRequest prB2 = request(pending, b2.getId(), c.getId());
        assertEquals(150000L, prA.getAmount());
        assertEquals(100000L, prB1.getAmount());
        assertEquals(150000L, prB2.getAmount());
        String formula = payments.parseBreakdownJson(prA.getBreakdownJson()).getFormula();
        assertTrue(formula.contains("B1") && formula.contains("B2"), formula);
        UUID prAId = prA.getId(), prB1Id = prB1.getId(), prB2Id = prB2.getId();

        if (aPaysFirst) {
            complete(payments, prAId, c.getId());
            List<Transaction> forB1 = transactions.findByRelatedPaymentRequestId(prB1Id);
            List<Transaction> forB2 = transactions.findByRelatedPaymentRequestId(prB2Id);
            assertEquals(1, forB1.size());
            assertEquals(1, forB2.size());
            assertEquals(b1.getId(), forB1.get(0).getPayer().getId());
            assertEquals(100000L, forB1.get(0).getTotalAmount());
            assertEquals(b2.getId(), forB2.get(0).getPayer().getId());
            assertEquals(50000L, forB2.get(0).getTotalAmount());
        } else {
            complete(payments, prB1Id, c.getId());
            complete(payments, prB2Id, c.getId());
            assertEquals(2, transactions.findByRelatedPaymentRequestId(prAId).size());
        }
        assertDerivedBalances(a, b1, b2, c);

        if (aPaysFirst) {
            complete(payments, prB1Id, c.getId());
            assertDerivedBalances(a, b1, b2, c);
            complete(payments, prB2Id, c.getId());
        } else {
            complete(payments, prAId, c.getId());
        }
        assertSettled(group.getId(), List.of(a.getId(), b1.getId(), b2.getId(), c.getId()));
    }

    @ParameterizedTest(name = "D pays first={0}")
    @CsvSource({"true", "false"})
    void interimPlanFollowsEdgeThatIsTransferredAgain(boolean dPaysFirst) {
        services();
        User a = user("A", 0L), b = user("B", -300000L), c = user("C", 500000L), d = user("D", -200000L);
        Group group = Group.builder().name("chain").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 200000L);
        UUID bc = invoice(group, c, b, 500000L);
        UUID da = invoice(group, a, d, 200000L);
        reload();

        // A→C (sinh từ A–B) bị chuyển tiếp hết sang D→C: không còn yêu cầu A→C.
        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        assertEquals(2, pending.size());
        PaymentRequest prD = request(pending, d.getId(), c.getId());
        PaymentRequest prB = request(pending, b.getId(), c.getId());
        assertEquals(200000L, prD.getAmount());
        assertEquals(300000L, prB.getAmount());
        UUID prDId = prD.getId(), prBId = prB.getId();

        if (dPaysFirst) complete(payments, prDId, c.getId());
        else complete(payments, prBId, c.getId());
        assertEquals(1, transactions.findByRelatedPaymentRequestId(dPaysFirst ? prBId : prDId).size(),
                "Kế hoạch giao dịch tạm phải đi theo yêu cầu D→C");
        assertDerivedBalances(a, b, c, d);

        if (dPaysFirst) complete(payments, prBId, c.getId());
        else complete(payments, prDId, c.getId());
        for (UUID id : List.of(ab, bc, da)) assertPaid(id);
        assertSettled(group.getId(), List.of(a.getId(), b.getId(), c.getId(), d.getId()));
    }

    /**
     * Nhóm ngẫu nhiên 3–7 người, bill và thứ tự thanh toán ngẫu nhiên. Sau mỗi lần thanh toán:
     * số dư suy ra từ bill khớp số dư thực. Cuối cùng: mọi bill PAID, số dư về 0, kỳ sau không sinh nợ.
     */
    @ParameterizedTest(name = "seed={0}")
    @org.junit.jupiter.params.provider.MethodSource("seeds")
    void randomGroupsStayConsistent(long seed) {
        services();
        java.util.Random rnd = new java.util.Random(seed);
        int n = 3 + rnd.nextInt(5);
        int bills = 3 + rnd.nextInt(14);
        long[][] owes = new long[n][n]; // owes[d][c]
        int[][] plan = new int[bills][3];
        for (int i = 0; i < bills; i++) {
            int payer = rnd.nextInt(n), debtor = rnd.nextInt(n - 1);
            if (debtor >= payer) debtor++;
            long amount = 1000L * (1 + rnd.nextInt(rnd.nextBoolean() ? 10 : 300));
            plan[i] = new int[]{payer, debtor, (int) amount};
            owes[debtor][payer] += amount;
        }
        User[] people = new User[n];
        for (int i = 0; i < n; i++) {
            long bal = 0;
            for (int j = 0; j < n; j++) bal += owes[j][i] - owes[i][j];
            people[i] = user("S" + seed + "U" + i, bal);
        }
        Group group = Group.builder().name("rnd-" + seed).createdBy(people[0]).build();
        em.persist(group);
        for (int[] b : plan) invoice(group, people[b[0]], people[b[1]], b[2]);
        reload();
        List<UUID> userIds = java.util.Arrays.stream(people).map(User::getId).toList();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        // Không có chuyển khoản hai chiều, và tổng yêu cầu của mỗi người bằng số dư ròng.
        Set<String> directions = pending.stream()
                .map(p -> p.getDebtor().getId() + ">" + p.getCreditor().getId()).collect(Collectors.toSet());
        for (PaymentRequest p : pending) {
            assertFalse(directions.contains(p.getCreditor().getId() + ">" + p.getDebtor().getId()),
                    "TWO_WAY seed=" + seed);
        }
        for (UUID id : userIds) {
            long net = pending.stream().mapToLong(p -> (p.getCreditor().getId().equals(id) ? p.getAmount() : 0)
                    - (p.getDebtor().getId().equals(id) ? p.getAmount() : 0)).sum();
            assertEquals(users.findById(id).orElseThrow().getBalance(), net, "PR_SUM seed=" + seed);
        }
        assertDerivedBalancesById(userIds, seed, "AFTER_SETTLE");

        List<UUID[]> order = new java.util.ArrayList<>(pending.stream()
                .map(p -> new UUID[]{p.getId(), p.getCreditor().getId()}).toList());
        java.util.Collections.shuffle(order, rnd);
        for (UUID[] step : order) {
            complete(payments, step[0], step[1]);
            try {
                assertDerivedBalancesById(userIds, seed, "DURING_PAYMENTS");
            } catch (AssertionError e) {
                if (duringFailure == null) duringFailure = e;
            }
        }
        assertTrue(shares.findByTransactionGroupIdAndIsPaidFalse(group.getId()).isEmpty(), "FINAL_UNPAID seed=" + seed);
        for (UUID id : userIds) assertEquals(0L, users.findById(id).orElseThrow().getBalance(), "FINAL_BALANCE seed=" + seed);
        assertTrue(settle(group.getId(), LocalDateTime.now().plusMonths(1)).isEmpty(), "FINAL_REBILL seed=" + seed);
        if (duringFailure != null) throw duringFailure;
    }

    private AssertionError duringFailure;

    static java.util.stream.LongStream seeds() {
        return java.util.stream.LongStream.rangeClosed(1, 300);
    }

    private void assertDerivedBalancesById(List<UUID> ids, long seed, String stage) {
        java.util.Map<UUID, Long> derived = new java.util.HashMap<>();
        for (TransactionSharingMember s : shares.findOutstandingForUsers(ids)) {
            derived.merge(s.getUser().getId(), -s.getShareAmount(), Long::sum);
            derived.merge(s.getTransaction().getPayer().getId(), s.getShareAmount(), Long::sum);
        }
        for (UUID id : ids) {
            assertEquals(users.findById(id).orElseThrow().getBalance(), derived.getOrDefault(id, 0L),
                    stage + " seed=" + seed);
        }
    }

    private Set<UUID> ids(PaymentRequest pr) {
        return pr.getSharingMembers().stream().map(TransactionSharingMember::getId).collect(Collectors.toSet());
    }

    /** Số dư suy ra từ các bill UNPAID (kể cả giao dịch tạm) phải khớp số dư lưu trong DB. */
    private void assertDerivedBalances(User... people) {
        Set<UUID> ids = java.util.Arrays.stream(people).map(User::getId).collect(Collectors.toSet());
        java.util.Map<UUID, Long> derived = new java.util.HashMap<>();
        for (TransactionSharingMember s : shares.findOutstandingForUsers(ids)) {
            derived.merge(s.getUser().getId(), -s.getShareAmount(), Long::sum);
            derived.merge(s.getTransaction().getPayer().getId(), s.getShareAmount(), Long::sum);
        }
        for (UUID id : ids) {
            assertEquals(users.findById(id).orElseThrow().getBalance(), derived.getOrDefault(id, 0L),
                    "Số dư suy ra từ bill lệch với số dư thực của " + users.findById(id).orElseThrow().getFullName());
        }
    }

    @org.junit.jupiter.api.Test
    void threePersonCycleIsCancelledWithoutTwoWayTransfers() {
        services();
        User a = user("A", -70000L), b = user("B", 0L), c = user("C", 70000L);
        Group group = Group.builder().name("cycle").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 100000L);
        UUID bc = invoice(group, c, b, 100000L);
        UUID ca = invoice(group, a, c, 30000L);
        reload();

        List<PaymentRequest> pending = settle(group.getId(), LocalDateTime.now());
        assertEquals(1, pending.size(), "Chỉ được còn một lượt A→C, không có C→A");
        PaymentRequest prA = request(pending, a.getId(), c.getId());
        assertEquals(70000L, prA.getAmount());

        complete(payments, prA.getId(), c.getId());
        for (UUID id : List.of(ab, bc, ca)) assertPaid(id);
        assertSettled(group.getId(), List.of(a.getId(), b.getId(), c.getId()));
    }

    @org.junit.jupiter.api.Test
    void perfectCycleNeedsNoTransfer() {
        services();
        User a = user("A", 0L), b = user("B", 0L), c = user("C", 0L);
        Group group = Group.builder().name("perfect-cycle").createdBy(c).build();
        em.persist(group);
        UUID ab = invoice(group, b, a, 50000L);
        UUID bc = invoice(group, c, b, 50000L);
        UUID ca = invoice(group, a, c, 50000L);
        reload();

        assertTrue(settle(group.getId(), LocalDateTime.now()).isEmpty());
        for (UUID id : List.of(ab, bc, ca)) assertPaid(id);
        assertSettled(group.getId(), List.of(a.getId(), b.getId(), c.getId()));
    }

    private void complete(PaymentRequestService service, UUID id, UUID creditorId) {
        PaymentRequest pr = requests.findById(id).orElseThrow();
        pr.setStatus(PaymentRequestStatus.WAITING_APPROVE);
        reload();
        service.approvePayment(id, new CustomUserDetails(users.findById(creditorId).orElseThrow()));
        reload();
    }

    private void assertPaid(UUID id) {
        TransactionSharingMember sm = shares.findById(id).orElseThrow();
        assertTrue(sm.getIsPaid(), "Unpaid share: " + id);
        assertNotNull(sm.getPaidAt());
    }

    private void reload() { em.flush(); em.clear(); }

    private User user(String name, long balance) {
        User u = User.builder().fullName(name).email(name + "@test.example")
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
