package com.kai.billingsharing.repository;

import com.kai.billingsharing.entity.PaymentRequest;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PaymentRequestRepository extends JpaRepository<PaymentRequest, UUID>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<PaymentRequest> {

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT pr FROM PaymentRequest pr LEFT JOIN pr.sharingMembers sm " +
            "LEFT JOIN pr.transaction tx LEFT JOIN pr.sharingMember primaryShare " +
            "WHERE tx.id = :transactionId OR primaryShare.transaction.id = :transactionId " +
            "OR sm.transaction.id = :transactionId")
    List<PaymentRequest> findLinkedToTransaction(@org.springframework.data.repository.query.Param("transactionId") UUID transactionId);

    List<PaymentRequest> findByDebtorIdOrderByCreatedAtDesc(UUID debtorId);

    List<PaymentRequest> findByCreditorIdOrderByCreatedAtDesc(UUID creditorId);

    List<PaymentRequest> findByDebtorIdAndStatusOrderByCreatedAtDesc(UUID debtorId, PaymentRequestStatus status);

    List<PaymentRequest> findByCreditorIdAndStatusOrderByCreatedAtDesc(UUID creditorId, PaymentRequestStatus status);

    List<PaymentRequest> findByStatus(PaymentRequestStatus status);

    boolean existsBySharingMemberId(UUID sharingMemberId);

    Optional<PaymentRequest> findBySharingMemberId(UUID sharingMemberId);

    @org.springframework.data.jpa.repository.Query("SELECT pr FROM PaymentRequest pr WHERE (pr.group.id = :groupId OR (pr.transaction IS NOT NULL AND pr.transaction.group.id = :groupId)) AND pr.status IN :statuses ORDER BY pr.createdAt DESC")
    List<PaymentRequest> findActiveRequestsByGroupId(@org.springframework.data.repository.query.Param("groupId") UUID groupId, @org.springframework.data.repository.query.Param("statuses") java.util.Collection<PaymentRequestStatus> statuses);

    default List<PaymentRequest> findByTransactionGroupIdAndStatusIn(UUID groupId, java.util.Collection<PaymentRequestStatus> statuses) {
        return findActiveRequestsByGroupId(groupId, statuses);
    }

    @org.springframework.data.jpa.repository.Query("SELECT CASE WHEN COUNT(pr) > 0 THEN true ELSE false END FROM PaymentRequest pr LEFT JOIN pr.sharingMembers sm WHERE (pr.sharingMember.id = :sharingMemberId OR sm.id = :sharingMemberId) AND pr.status IN :statuses")
    boolean existsBySharingMemberIdAndStatusIn(@org.springframework.data.repository.query.Param("sharingMemberId") UUID sharingMemberId, @org.springframework.data.repository.query.Param("statuses") java.util.Collection<PaymentRequestStatus> statuses);

    Optional<PaymentRequest> findByIdentify(String identify);

    /** [shareId, prId, status] cho mọi yêu cầu chứa phần chia (qua join table hoặc share chính). */
    @org.springframework.data.jpa.repository.Query("SELECT s.id, pr.id, pr.status FROM PaymentRequest pr JOIN pr.sharingMembers s WHERE s.id IN :ids")
    List<Object[]> findLinksBySharesInCollection(@org.springframework.data.repository.query.Param("ids") java.util.Collection<UUID> ids);

    @org.springframework.data.jpa.repository.Query("SELECT pr.sharingMember.id, pr.id, pr.status FROM PaymentRequest pr WHERE pr.sharingMember.id IN :ids")
    List<Object[]> findLinksByPrimaryShare(@org.springframework.data.repository.query.Param("ids") java.util.Collection<UUID> ids);

    List<PaymentRequest> findByBreakdownJsonContaining(String fragment);

    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT pr FROM PaymentRequest pr LEFT JOIN FETCH pr.sharingMembers WHERE pr.status IN :statuses")
    List<PaymentRequest> findWithSharesByStatusIn(@org.springframework.data.repository.query.Param("statuses") java.util.Collection<PaymentRequestStatus> statuses);

    boolean existsByIdentify(String identify);
}
