package com.kai.billingsharing.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GroupResponse {

    private java.util.Set<com.kai.billingsharing.entity.enums.EmailType> disabledEmailTypes;
    private UUID id;
    private String name;
    private List<Integer> summaryDayOfMonth;
    private boolean autoSettleMonthly;
    private UUID createdById;
    private String createdByName;
    private Long myBalanceInGroup;
    private long memberCount;
    private List<GroupMemberResponse> members;
    private LocalDateTime createdAt;
}
