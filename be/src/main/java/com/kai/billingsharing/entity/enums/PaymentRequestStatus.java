package com.kai.billingsharing.entity.enums;

public enum PaymentRequestStatus {
    PENDING,
    WAITING_APPROVE,
    COMPLETED,
    /** Admin hủy: bill được giải phóng để cấn trừ lại ở kỳ sau. Trạng thái cuối, không thanh toán được nữa. */
    CANCELLED
}
