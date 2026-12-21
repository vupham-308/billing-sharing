package com.kai.billingsharing.controller;

import com.kai.billingsharing.dto.response.PageResponse;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.service.AdminPaymentRequestService;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/payment-requests")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminPaymentRequestController {
    private final AdminPaymentRequestService service;

    public record ReasonRequest(@Size(max = 1000) String reason) {}

    @GetMapping
    public PageResponse<AdminPaymentRequestService.Row> list(@RequestParam(required = false) UUID groupId,
                                                             @RequestParam(required = false) PaymentRequestStatus status,
                                                             @RequestParam(required = false) String search,
                                                             @RequestParam(defaultValue = "0") int page,
                                                             @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100)
            throw new AppException("Trang phải >= 0 và số dòng mỗi trang từ 1 đến 100", HttpStatus.BAD_REQUEST);
        return service.list(groupId, status, search, page, size);
    }

    @GetMapping("/{id}")
    public AdminPaymentRequestService.Detail detail(@PathVariable UUID id) {
        return service.detail(id);
    }

    public record StatusRequest(PaymentRequestStatus status, @Size(max = 1000) String reason) {}

    @PutMapping("/{id}/status")
    public AdminPaymentRequestService.Row changeStatus(@PathVariable UUID id, @jakarta.validation.Valid @RequestBody StatusRequest request) {
        return service.changeStatus(id, request.status(), request.reason());
    }

    @PostMapping("/{id}/complete")
    public AdminPaymentRequestService.Row complete(@PathVariable UUID id, @RequestBody ReasonRequest request) {
        return service.complete(id, request.reason());
    }

    @PostMapping("/{id}/cancel")
    public List<UUID> cancel(@PathVariable UUID id, @RequestBody ReasonRequest request) {
        return service.cancel(id, request.reason());
    }
}
