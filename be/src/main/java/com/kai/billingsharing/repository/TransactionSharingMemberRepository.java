package com.kai.billingsharing.repository;

import com.kai.billingsharing.entity.TransactionSharingMember;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TransactionSharingMemberRepository extends JpaRepository<TransactionSharingMember, UUID> {

    List<TransactionSharingMember> findByTransactionId(UUID transactionId);

    void deleteByTransactionId(UUID transactionId);

    List<TransactionSharingMember> findByTransactionIdIn(Collection<UUID> transactionIds);

    Optional<TransactionSharingMember> findByTransactionIdAndUserId(UUID transactionId, UUID userId);

    List<TransactionSharingMember> findByTransactionGroupIdAndIsPaidFalse(UUID groupId);

    @Query("SELECT s FROM TransactionSharingMember s JOIN FETCH s.user u " +
            "JOIN FETCH s.transaction t JOIN FETCH t.group JOIN FETCH t.payer " +
            "WHERE t.createdAt >= :start AND t.createdAt < :end AND u.isActive = true " +
            "AND u.id <> t.payer.id " +
            // Giao dịch điều chỉnh tạm của cấn trừ không phải hóa đơn mới. Chúng vẫn được
            // tính trong findOutstandingForUsers vì giữ cho tổng nợ suy ra từ bill khớp thực tế.
            "AND (t.isAdjustment = false OR t.isAdjustment IS NULL) " +
            "ORDER BY t.createdAt, t.id")
    List<TransactionSharingMember> findNewInvoiceShares(
            @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Query("SELECT s FROM TransactionSharingMember s JOIN FETCH s.transaction t " +
            "JOIN FETCH s.user JOIN FETCH t.payer " +
            "WHERE s.isPaid = false AND s.user.id <> t.payer.id " +
            "AND (s.user.id IN :userIds OR t.payer.id IN :userIds)")
    List<TransactionSharingMember> findOutstandingForUsers(@Param("userIds") Collection<UUID> userIds);

    /** Mọi phần chia chưa trả (trừ phần của chính người ứng tiền), kèm giao dịch, nhóm, người trả. */
    @Query("SELECT s FROM TransactionSharingMember s JOIN FETCH s.transaction t " +
            "JOIN FETCH s.user JOIN FETCH t.payer JOIN FETCH t.group " +
            "WHERE (s.isPaid = false OR s.isPaid IS NULL) AND s.user.id <> t.payer.id")
    List<TransactionSharingMember> findAllOutstanding();
}
