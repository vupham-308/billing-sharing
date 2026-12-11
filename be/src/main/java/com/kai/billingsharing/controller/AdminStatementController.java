package com.kai.billingsharing.controller;

import com.kai.billingsharing.dto.response.ManualSettlementResponse;
import com.kai.billingsharing.service.AdminStatementService;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/statements")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminStatementController {
    private final AdminStatementService service;

    public record ReasonRequest(@Size(max = 1000) String reason) {}

    @GetMapping
    public List<AdminStatementService.PeriodRow> list(@RequestParam UUID groupId) {
        return service.list(groupId);
    }

    @GetMapping("/{periodId}")
    public AdminStatementService.PeriodDetail detail(@PathVariable UUID periodId) {
        return service.detail(periodId);
    }

    @PostMapping("/groups/{groupId}/preview")
    public AdminStatementService.Preview preview(@PathVariable UUID groupId) {
        return service.preview(groupId);
    }

    @PostMapping("/groups/{groupId}/settle")
    public ManualSettlementResponse settle(@PathVariable UUID groupId, @RequestBody ReasonRequest request) {
        return service.settle(groupId, request.reason());
    }
}
