package com.kai.billingsharing.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SharingMemberDetailResponse {

    private UUID id;
    private UUID userId;
    private String email;
    private String fullName;
    private Long shareAmount;
    private Boolean isPaid;
    private LocalDateTime paidAt;
    // Chỉ trang admin điền: yêu cầu thanh toán chứa phần chia này (ưu tiên yêu cầu đang chờ).
    private UUID paymentRequestId;
    private String paymentRequestStatus;
}
