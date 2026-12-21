package com.kai.billingsharing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kai.billingsharing.dto.response.*;
import com.kai.billingsharing.repository.StatementPeriodRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Read-only enrichment from immutable snapshots belonging to the same statement. */
@Service
@RequiredArgsConstructor
public class SnapshotBreakdownExplanation {
    private final StatementPeriodRepository periods;
    private final ObjectMapper mapper = new ObjectMapper();

    @Transactional(readOnly = true)
    public void enrich(PaymentRequestResponse response) {
        if (response.getBreakdown() == null || response.getBreakdown().getOriginalDebtSource() != null || response.getGroupId() == null) return;
        for (var period : periods.findByGroupIdOrderByPeriodNumberDesc(response.getGroupId())) {
            try {
                JsonNode root = mapper.readTree(period.getSnapshotJson());
                JsonNode items = root.isArray() ? root : root.path("items");
                JsonNode own = null;
                for (JsonNode item : items) if (response.getId().toString().equals(item.path("requestId").asText())) { own = item; break; }
                if (own == null) continue;
                enrichFromItems(response, own, items);
                if (response.getBreakdown().getOriginalDebtSource() != null) return;
                // A carried-forward request may have an earlier complete snapshot. Never combine periods.
            } catch (Exception ignored) { /* A malformed historical snapshot is not a reason to guess. */ }
        }
    }

    private PaymentRequestBreakdownResponse breakdown(JsonNode item) throws Exception {
        JsonNode node = item.path("breakdown");
        return node.isTextual() ? mapper.readValue(node.asText(), PaymentRequestBreakdownResponse.class)
                : mapper.treeToValue(node, PaymentRequestBreakdownResponse.class);
    }

    private void enrichFromItems(PaymentRequestResponse response, JsonNode own, JsonNode items) throws Exception {
        var original = breakdown(own);
        attachDebtorSources(response.getBreakdown(), own, items);
        if (original == null || nz(original.getTransferredDebtAmount()) != 0 || nz(original.getCycleOffsetAmount()) != 0) return;
        var matches = new ArrayList<PaymentRequestBreakdownResponse.ThirdPartySource>();
        var contributors = new ArrayList<JsonNode>();
        for (JsonNode item : items) {
            if (item == own || !item.path("creditorId").equals(own.path("creditorId"))) continue;
            var other = breakdown(item);
            if (other == null || other.getTransferSources() == null) continue;
            for (var source : other.getTransferSources()) {
                if (Objects.equals(source.getPersonName(), own.path("debtorName").asText())
                        && Objects.equals(source.getCounterpartName(), own.path("creditorName").asText())) {
                    matches.add(source); contributors.add(item);
                }
            }
        }
        if (matches.size() != 1) return; // Ambiguous chains need their original snapshot, not inferred totals.
        var source = matches.get(0);
        if (source.getItems() == null || source.getItems().isEmpty() || source.getDebtTotal() == null || source.getAmount() == null) return;
        long signed = 0;
        for (var i : source.getItems()) {
            if (i.getAmount() == null || i.getAmount() < 0 || i.getTransactionId() == null) return;
            signed = Math.addExact(signed, Boolean.TRUE.equals(i.getIsNetted()) ? -i.getAmount() : i.getAmount());
        }
        if (signed != source.getDebtTotal() || source.getAmount() <= 0 || signed - source.getAmount() != nz(original.getNetAmount())
                || nz(original.getNetAmount()) != nz(response.getAmount())) return;
        var remaining = new ArrayList<PaymentRequestItemResponse>();
        remaining.addAll(original.getDebtItems()); remaining.addAll(original.getNettedItems());
        if (!source.getItems().containsAll(remaining)) return;
        var actor = contributors.get(0);
        var offset = original.getOffsetSources().stream().filter(s -> Objects.equals(s.getPersonName(), actor.path("debtorName").asText())).findFirst().orElse(null);
        if (offset == null) return;
        // Clone: amount comes explicitly from the other request's immutable transfer source.
        var fullOffset = mapper.convertValue(offset, PaymentRequestBreakdownResponse.ThirdPartySource.class);
        fullOffset.setAmount(source.getAmount());
        var target = response.getBreakdown();
        target.setOriginalDebtSource(mapper.convertValue(source, PaymentRequestBreakdownResponse.ThirdPartySource.class));
        target.setFullOffsetSources(List.of(fullOffset));
        target.setFullTransferOutSources(List.of());
    }
    private void attachDebtorSources(PaymentRequestBreakdownResponse target, JsonNode own, JsonNode items) throws Exception {
        if (target.getTransferSources() == null) return;
        for (var source : target.getTransferSources()) {
            if (source.getDebtorSource() != null || source.getAmount() == null) continue;
            var matches = new ArrayList<PaymentRequestBreakdownResponse.ThirdPartySource>();
            for (JsonNode item : items) {
                if (!item.path("creditorId").equals(own.path("creditorId"))
                        || !Objects.equals(item.path("debtorName").asText(), source.getPersonName())) continue;
                var other = breakdown(item);
                if (other == null || other.getOffsetSources() == null) continue;
                for (var offset : other.getOffsetSources()) {
                    if (!Objects.equals(offset.getPersonName(), own.path("debtorName").asText())
                            || !Objects.equals(offset.getCounterpartName(), source.getPersonName())
                            || offset.getItems() == null || offset.getItems().isEmpty() || offset.getDebtTotal() == null
                            || source.getAmount() <= 0 || source.getAmount() > offset.getDebtTotal()) continue;
                    long total = 0;
                    for (var bill : offset.getItems()) total = Math.addExact(total,
                            Boolean.TRUE.equals(bill.getIsNetted()) ? -bill.getAmount() : bill.getAmount());
                    if (total == offset.getDebtTotal()) matches.add(offset);
                }
            }
            if (matches.size() == 1) {
                var debtorSource = mapper.convertValue(matches.get(0), PaymentRequestBreakdownResponse.ThirdPartySource.class);
                debtorSource.setAmount(source.getAmount());
                source.setDebtorSource(debtorSource);
            }
        }
    }
    private static long nz(Long value) { return value == null ? 0 : value; }
}
