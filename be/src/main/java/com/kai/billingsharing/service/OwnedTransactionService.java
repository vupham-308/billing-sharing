package com.kai.billingsharing.service;

import com.kai.billingsharing.dto.request.AdminTransactionUpdateRequest;
import com.kai.billingsharing.entity.Transaction;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.TransactionRepository;
import com.kai.billingsharing.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OwnedTransactionService {
    private final TransactionRepository transactions;
    private final AdminTransactionService mutations;

    private void requireOwner(UUID id, CustomUserDetails user) {
        Transaction tx = transactions.findById(id)
                .orElseThrow(() -> new AppException("Hóa đơn không tồn tại", HttpStatus.NOT_FOUND));
        if (!tx.getPayer().getId().equals(user.getId()))
            throw new AppException("Bạn chỉ được sửa hoặc xóa hóa đơn do chính mình tạo", HttpStatus.FORBIDDEN);
        if (Boolean.TRUE.equals(tx.getIsAdjustment()))
            throw new AppException("Không thể sửa hoặc xóa giao dịch cấn trừ tự động", HttpStatus.CONFLICT);
        if (tx.getGroup().getDeletedAt() != null)
            throw new AppException("Nhóm đã bị xóa", HttpStatus.CONFLICT);
    }

    @Transactional
    public void update(UUID id, AdminTransactionUpdateRequest request, CustomUserDetails user) {
        requireOwner(id, user);
        mutations.update(id, new AdminTransactionUpdateRequest(request.title(), request.totalAmount(),
                request.sharingMembers(), "Người tạo sửa hóa đơn"));
    }

    @Transactional
    public void delete(UUID id, CustomUserDetails user) {
        requireOwner(id, user);
        mutations.delete(id, true, "Người tạo xóa hóa đơn");
    }
}
