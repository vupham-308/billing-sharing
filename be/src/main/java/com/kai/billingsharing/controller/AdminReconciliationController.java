package com.kai.billingsharing.controller;

import com.kai.billingsharing.service.AdminReconciliationService;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/reconciliation")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminReconciliationController {
    private final AdminReconciliationService service;

    public record ReasonRequest(@Size(max = 1000) String reason) {}
    public record RecalculateRequest(List<UUID> userIds, @Size(max = 1000) String reason) {}
    public record MarkPaidRequest(List<UUID> shareIds, @Size(max = 1000) String reason) {}

    @GetMapping
    public AdminReconciliationService.Report report() {
        return service.report();
    }

    @PostMapping("/recalculate-balances")
    public List<AdminReconciliationService.BalanceChange> recalculate(@RequestBody RecalculateRequest request) {
        return service.recalculate(request.userIds(), request.reason());
    }

    @PostMapping("/shares/mark-paid")
    public Map<String, Integer> markPaid(@RequestBody MarkPaidRequest request) {
        return Map.of("updated", service.markSharesPaid(request.shareIds(), request.reason()));
    }

    @PostMapping("/interims/{transactionId}/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteInterim(@PathVariable UUID transactionId, @RequestBody ReasonRequest request) {
        service.deleteInterim(transactionId, request.reason());
    }
}
