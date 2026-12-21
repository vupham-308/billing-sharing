package com.kai.billingsharing.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentRequestBreakdownResponse {
    private Long grossDebt;        // Tổng nợ gốc ban đầu (VD: 80.000)
    private Long nettedCredit;     // Tổng số tiền được cấn trừ (VD: 30.000)
    private Long netAmount;        // Số tiền thực chuyển sau cấn trừ (VD: 50.000)
    private String formula;        // Công thức giải trình trực quan
    private String periodTitle;    // Tên khoản nợ lấy theo kỳ sao kê (VD: Kỳ sao kê 1/9 - 1/10)
    private String debtorName;
    private String creditorName;

    // Multilateral netting (Cấn trừ nợ đa phương)
    private Long directDebtAmount;        // Nợ trực tiếp với chủ nợ (VD: 100.000)
    private Long transferredDebtAmount;   // Nhận nợ thay thành viên khác (+10.000)
    private Long offsetCreditAmount;      // Được giảm nợ do thành viên khác trả thay (-10.000)
    private Long cycleOffsetAmount;       // Được giảm nợ do triệt tiêu nợ vòng 3 người
    private String nettingDetailNote;     // Diễn giải chi tiết cấn trừ
    private String transferredDebtorName; // Tên thành viên liên đới (nhiều người cách nhau dấu phẩy)

    // Không còn được ghi: chỉ giữ để đọc breakdown_json của các yêu cầu cũ
    // (ObjectMapper báo lỗi với key lạ). Giao dịch tạm giờ dùng interimPlans.
    @Deprecated
    private UUID linkedPaymentRequestId;
    @Deprecated
    private UUID transferredDebtorId;
    @Deprecated
    @Builder.Default
    private List<UUID> transferredShareIds = new ArrayList<>();

    // Giao dịch tạm cần tạo khi yêu cầu này hoàn tất mà yêu cầu đối ứng chưa hoàn tất
    @Builder.Default
    private List<InterimPlan> interimPlans = new ArrayList<>();

    @Builder.Default
    private List<PaymentRequestItemResponse> debtItems = new ArrayList<>();   // Các hóa đơn nợ gốc

    @Builder.Default
    private List<PaymentRequestItemResponse> nettedItems = new ArrayList<>(); // Các hóa đơn cấn trừ từ chủ nợ

    // Snapshot giải trình trước khi chuyển hóa đơn; không dùng để đánh dấu thanh toán.
    private ThirdPartySource originalDebtSource;
    private List<ThirdPartySource> fullOffsetSources;
    private List<ThirdPartySource> fullTransferOutSources;

    // Hóa đơn đứng sau các dòng trả thay (chỉ có ở sao kê chốt sau khi thêm trường này).
    @Builder.Default
    private List<ThirdPartySource> offsetSources = new ArrayList<>();   // Người khác nợ debtor, trả thẳng cho creditor
    @Builder.Default
    private List<ThirdPartySource> transferSources = new ArrayList<>(); // Debtor trả thay khoản người khác nợ creditor

    /** personName nợ counterpartName; amount là phần lấy từ khoản đó, debtTotal là tổng ròng các hóa đơn. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ThirdPartySource {
        private String personName;
        private String counterpartName;
        private Long amount;
        private Long debtTotal;
        private List<PaymentRequestItemResponse> items = new ArrayList<>();
        // Chiều nợ A -> B (debtor đang nợ người được trả thay bao nhiêu) để giải trình nguồn cấn trừ.
        private ThirdPartySource debtorSource;
    }

    /** Giao dịch tạm "debtor nợ payer amount", tự xóa khi yêu cầu đối ứng hoàn tất. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InterimPlan {
        private UUID counterpartPaymentRequestId;
        private Long amount;
        private UUID payerId;
        private UUID debtorId;
        private String title;
    }
}
