package com.kai.billingsharing.repository;

import com.kai.billingsharing.entity.AdminAuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AdminAuditLogRepository extends JpaRepository<AdminAuditLog, UUID> {
    Page<AdminAuditLog> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);

    Page<AdminAuditLog> findByTargetIdOrderByCreatedAtDescIdDesc(String targetId, Pageable pageable);

    Page<AdminAuditLog> findByActionOrderByCreatedAtDescIdDesc(String action, Pageable pageable);
}
