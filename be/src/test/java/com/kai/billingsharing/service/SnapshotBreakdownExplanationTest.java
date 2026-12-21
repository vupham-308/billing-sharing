package com.kai.billingsharing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kai.billingsharing.dto.response.*;
import com.kai.billingsharing.entity.StatementPeriod;
import com.kai.billingsharing.repository.StatementPeriodRepository;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SnapshotBreakdownExplanationTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final StatementPeriodRepository periods = mock(StatementPeriodRepository.class);
    private final SnapshotBreakdownExplanation service = new SnapshotBreakdownExplanation(periods);
    private final UUID id = UUID.randomUUID(), group = UUID.randomUUID();
    private Map<String, Object> bill(String id, long amount, boolean netted) {
        return Map.of("transactionId", id, "transactionTitle", "Bill " + id, "amount", amount, "isNetted", netted);
    }
    private final String kept = UUID.randomUUID().toString(), moved = UUID.randomUUID().toString(), reverse = UUID.randomUUID().toString();
    private PaymentRequestResponse setup(boolean wrongAmount, boolean differentPeriod) throws Exception {
        var residual = Map.of("netAmount", 250000, "offsetCreditAmount", 300000, "grossDebt", 1250000,
                "debtItems", List.of(bill(kept, 1250000, false)), "nettedItems", List.of(bill(reverse, 700000, true)),
                "offsetSources", List.of(Map.of("personName", "A", "counterpartName", "B", "amount", 300000, "debtTotal", 550000, "items", List.of())));
        var source = Map.of("personName", "B", "counterpartName", "C", "amount", wrongAmount ? 549000 : 550000,
                "debtTotal", 800000, "items", List.of(bill(kept, 1250000, false), bill(moved, 250000, false), bill(reverse, 700000, true)));
        var own = Map.of("requestId", id.toString(), "debtorId", "b", "creditorId", "c", "debtorName", "B", "creditorName", "C", "breakdown", mapper.writeValueAsString(residual));
        var other = Map.of("requestId", UUID.randomUUID().toString(), "debtorId", "a", "creditorId", "c", "debtorName", "A", "creditorName", "C", "breakdown", mapper.writeValueAsString(Map.of("transferSources", List.of(source))));
        var first = StatementPeriod.builder().snapshotJson(mapper.writeValueAsString(Map.of("items", differentPeriod ? List.of(own) : List.of(own, other)))).build();
        var second = StatementPeriod.builder().snapshotJson(mapper.writeValueAsString(Map.of("items", List.of(other)))).build();
        when(periods.findByGroupIdOrderByPeriodNumberDesc(group)).thenReturn(List.of(first, second));
        return PaymentRequestResponse.builder().id(id).groupId(group).amount(250000L)
                .breakdown(mapper.convertValue(residual, PaymentRequestBreakdownResponse.class)).build();
    }
    @Test void restoresExplanationFromExplicitBillsAndTransferInSameSnapshotWithoutChangingHistory() throws Exception {
        var response = setup(false, false);
        String history = periods.findByGroupIdOrderByPeriodNumberDesc(group).get(0).getSnapshotJson();
        service.enrich(response);
        var b = response.getBreakdown();
        assertNotNull(b.getOriginalDebtSource());
        assertEquals(800000L, b.getOriginalDebtSource().getDebtTotal());
        assertEquals(3, b.getOriginalDebtSource().getItems().size());
        assertEquals(550000L, b.getFullOffsetSources().get(0).getAmount());
        assertEquals(300000L, b.getOffsetSources().get(0).getAmount());
        assertEquals(history, periods.findByGroupIdOrderByPeriodNumberDesc(group).get(0).getSnapshotJson());
    }
    @Test void doesNotInferExplanationWhenSnapshotAmountsDoNotReconcile() throws Exception {
        var response = setup(true, false); service.enrich(response);
        assertNull(response.getBreakdown().getOriginalDebtSource());
    }
    @Test void restoresBothDirectionsFromSyntheticStatementBills() throws Exception {
        String json = new String(getClass().getResourceAsStream("/fixtures/sample-statement-explanation.json").readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        var snapshot = mapper.readTree(json);
        when(periods.findByGroupIdOrderByPeriodNumberDesc(group)).thenReturn(List.of(StatementPeriod.builder().snapshotJson(json).build()));
        var kai = snapshot.path("items").get(0);
        var response = PaymentRequestResponse.builder().id(UUID.fromString(kai.path("requestId").asText())).groupId(group).amount(250000L)
                .breakdown(mapper.treeToValue(kai.path("breakdown"), PaymentRequestBreakdownResponse.class)).build();
        service.enrich(response);
        var source = response.getBreakdown().getOriginalDebtSource();
        assertNotNull(source);
        assertEquals(24, source.getItems().stream().filter(i -> !i.getIsNetted()).count());
        assertEquals(1500000L, source.getItems().stream().filter(i -> !i.getIsNetted()).mapToLong(i -> i.getAmount()).sum());
        assertEquals(700000L, source.getItems().stream().filter(i -> i.getIsNetted()).mapToLong(i -> i.getAmount()).sum());
        assertEquals(800000L, source.getDebtTotal());
        assertEquals(550000L, response.getBreakdown().getFullOffsetSources().get(0).getAmount());
        var hung = snapshot.path("items").get(1);
        var second = PaymentRequestResponse.builder().id(UUID.fromString(hung.path("requestId").asText())).groupId(group).amount(1900000L)
                .breakdown(mapper.treeToValue(hung.path("breakdown"), PaymentRequestBreakdownResponse.class)).build();
        service.enrich(second);
        var debtor = second.getBreakdown().getTransferSources().get(0).getDebtorSource();
        assertNotNull(debtor);
        assertEquals(550000L, debtor.getAmount());
        assertEquals(18, debtor.getItems().size());
        assertEquals(800000L, debtor.getItems().stream().filter(i -> !i.getIsNetted()).mapToLong(i -> i.getAmount()).sum());
        assertEquals(250000L, debtor.getItems().stream().filter(i -> i.getIsNetted()).mapToLong(i -> i.getAmount()).sum());
    }
    @Test void neverBorrowsSourcesFromAnotherPeriod() throws Exception {
        var response = setup(false, true); service.enrich(response);
        assertNull(response.getBreakdown().getOriginalDebtSource());
    }
}
