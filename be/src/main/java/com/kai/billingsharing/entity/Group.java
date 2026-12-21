package com.kai.billingsharing.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Nationalized;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "groups")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Group {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", updatable = false, nullable = false)
    private UUID id;

    @Nationalized
    @Column(name = "name", nullable = false, columnDefinition = "NVARCHAR(255)")
    private String name;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "group_summary_days", joinColumns = @JoinColumn(name = "group_id"))
    @Column(name = "day_of_month")
    @Builder.Default
    private List<Integer> summaryDayOfMonth = new java.util.ArrayList<>();

    @Builder.Default
    @Column(name = "auto_settle_monthly")
    private Boolean autoSettleMonthly = true;

    public boolean isAutoSettleEnabled() {
        return !Boolean.FALSE.equals(autoSettleMonthly);
    }

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "group_disabled_email_types", joinColumns = @JoinColumn(name = "group_id"))
    @Column(name = "email_type", nullable = false)
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private java.util.Set<com.kai.billingsharing.entity.enums.EmailType> disabledEmailTypes = new java.util.HashSet<>();

    public boolean allowsEmail(com.kai.billingsharing.entity.enums.EmailType type) {
        return deletedAt == null && (disabledEmailTypes == null || !disabledEmailTypes.contains(type));
    }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_id", nullable = false)
    private User createdBy;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
