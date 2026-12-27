package com.kai.billingsharing.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.Nationalized;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.UUID;

/** Nhật ký thao tác của quản trị viên có ảnh hưởng tới dữ liệu tiền. Chỉ ghi thêm, không sửa. */
@Entity
@Table(name = "admin_audit_logs", indexes = {
        @Index(name = "IX_admin_audit_logs_created", columnList = "created_at"),
        @Index(name = "IX_admin_audit_logs_target", columnList = "target_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AdminAuditLog {
    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Column(name = "actor_id")
    private UUID actorId;

    @Nationalized
    @Column(name = "actor_name", length = 255)
    private String actorName;

    // Match the VARCHAR columns in migration 04 despite the global nationalized setting.
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "action", length = 64, nullable = false)
    private String action;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "target_type", length = 64, nullable = false)
    private String targetType;

    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "target_id", length = 64)
    private String targetId;

    @Nationalized
    @Column(name = "reason", length = 1000)
    private String reason;

    @Nationalized
    @Column(name = "detail_json", columnDefinition = "NVARCHAR(MAX)")
    private String detailJson;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
