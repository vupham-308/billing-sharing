package com.kai.billingsharing.controller;

import com.kai.billingsharing.dto.request.CreateTransactionRequest;
import com.kai.billingsharing.dto.response.PageResponse;
import com.kai.billingsharing.dto.response.TransactionDetailResponse;
import com.kai.billingsharing.security.CustomUserDetails;
import com.kai.billingsharing.service.TransactionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class TransactionController {

    private final TransactionService transactionService;
    private final com.kai.billingsharing.service.OwnedTransactionService ownedTransactions;

    @PutMapping("/api/v1/transactions/{transactionId}")
    public ResponseEntity<Void> updateTransaction(@PathVariable UUID transactionId,
            @Valid @RequestBody com.kai.billingsharing.dto.request.AdminTransactionUpdateRequest request,
            @AuthenticationPrincipal CustomUserDetails user) {
        ownedTransactions.update(transactionId, request, user);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/api/v1/transactions/{transactionId}")
    public ResponseEntity<Void> deleteTransaction(@PathVariable UUID transactionId,
            @AuthenticationPrincipal CustomUserDetails user) {
        ownedTransactions.delete(transactionId, user);
        return ResponseEntity.noContent().build();
    }


    @PostMapping("/api/v1/groups/{groupId}/transactions")
    public ResponseEntity<TransactionDetailResponse> createTransaction(
            @PathVariable UUID groupId,
            @Valid @RequestBody CreateTransactionRequest request,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        TransactionDetailResponse response = transactionService.createTransaction(groupId, request, currentUser);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/api/v1/groups/{groupId}/transactions")
    public ResponseEntity<PageResponse<TransactionDetailResponse>> getGroupTransactions(
            @PathVariable UUID groupId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate,
            @RequestParam(required = false) Boolean isPaid,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        Sort sortObj = Sort.by(Sort.Direction.DESC, "createdAt");
        if (sort != null && !sort.isBlank()) {
            String[] parts = sort.split(",");
            String property = parts[0].trim();
            Sort.Direction direction = (parts.length > 1 && parts[1].trim().equalsIgnoreCase("asc"))
                    ? Sort.Direction.ASC : Sort.Direction.DESC;
            sortObj = Sort.by(direction, property);
        }
        Pageable pageable = PageRequest.of(page, size, sortObj);

        PageResponse<TransactionDetailResponse> response = transactionService.getGroupTransactions(
                groupId,
                startDate,
                endDate,
                isPaid,
                pageable,
                currentUser
        );
        return ResponseEntity.ok(response);
    }

    @GetMapping("/api/v1/transactions/{transactionId}")
    public ResponseEntity<TransactionDetailResponse> getTransactionDetail(
            @PathVariable UUID transactionId,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        TransactionDetailResponse response = transactionService.getTransactionDetail(transactionId, currentUser);
        return ResponseEntity.ok(response);
    }
}
