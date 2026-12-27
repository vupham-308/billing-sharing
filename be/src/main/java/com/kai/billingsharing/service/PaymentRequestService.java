package com.kai.billingsharing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kai.billingsharing.dto.response.*;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.EmailType;
import com.kai.billingsharing.entity.enums.PaymentRequestStatus;
import com.kai.billingsharing.entity.enums.Role;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.*;
import com.kai.billingsharing.security.CustomUserDetails;
import com.kai.billingsharing.dto.webhook.SepayWebhookPayload;
import com.kai.billingsharing.util.PaymentDescriptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentRequestService {

    private final PaymentRequestRepository paymentRequestRepository;
    private final PaymentInfoRepository paymentInfoRepository;
    private final TransactionSharingMemberRepository sharingMemberRepository;
    private final TransactionRepository transactionRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final EmailOutboxService emailOutboxService;
    private final EmailService emailService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional(readOnly = true)
    public Object getMyPaymentRequests(String type, PaymentRequestStatus status, CustomUserDetails currentUser) {
        UUID currentUserId = currentUser.getId();

        List<PaymentRequest> debts;
        List<PaymentRequest> credits;

        if (status != null) {
            debts = paymentRequestRepository.findByDebtorIdAndStatusOrderByCreatedAtDesc(currentUserId, status);
            credits = paymentRequestRepository.findByCreditorIdAndStatusOrderByCreatedAtDesc(currentUserId, status);
        } else {
            debts = paymentRequestRepository.findByDebtorIdOrderByCreatedAtDesc(currentUserId);
            credits = paymentRequestRepository.findByCreditorIdOrderByCreatedAtDesc(currentUserId);
        }

        List<PaymentRequestResponse> debtResponses = debts.stream().map(this::mapToResponse).collect(Collectors.toList());
        List<PaymentRequestResponse> creditResponses = credits.stream().map(this::mapToResponse).collect(Collectors.toList());

        if ("DEBT".equalsIgnoreCase(type)) {
            return debtResponses;
        } else if ("CREDIT".equalsIgnoreCase(type)) {
            return creditResponses;
        } else {
            return PaymentRequestsSummaryResponse.builder()
                    .debts(debtResponses)
                    .credits(creditResponses)
                    .build();
        }
    }

    public String resolveTransactionTitle(PaymentRequest pr, PaymentRequestBreakdownResponse breakdown) {
        if (breakdown != null && breakdown.getPeriodTitle() != null && !breakdown.getPeriodTitle().isBlank()) {
            return breakdown.getPeriodTitle();
        }
        if (pr.getTransaction() != null && (breakdown == null || breakdown.getDebtItems() == null || breakdown.getDebtItems().isEmpty())) {
            return pr.getTransaction().getTitle();
        }
        if (breakdown != null && breakdown.getDebtItems() != null && !breakdown.getDebtItems().isEmpty()) {
            return breakdown.getDebtItems().stream().map(PaymentRequestItemResponse::getTransactionTitle).collect(Collectors.joining(", "));
        }
        if (pr.getTransaction() != null) {
            return pr.getTransaction().getTitle();
        }
        return pr.getGroup() != null ? "Tất toán nhóm " + pr.getGroup().getName() : "Tất toán công nợ";
    }

    public String resolveTransactionTitle(PaymentRequest pr) {
        PaymentRequestBreakdownResponse breakdown = parseBreakdownJson(pr.getBreakdownJson());
        return resolveTransactionTitle(pr, breakdown);
    }

    @Transactional
    public PaymentQrResponse getPaymentQr(UUID requestId, CustomUserDetails currentUser) {
        PaymentRequest request = paymentRequestRepository.findById(requestId)
                .orElseThrow(() -> new AppException("Yêu cầu thanh toán không tồn tại", HttpStatus.NOT_FOUND));

        UUID currentUserId = currentUser.getId();
        boolean isParty = request.getDebtor().getId().equals(currentUserId) || request.getCreditor().getId().equals(currentUserId);
        if (!isParty) {
            throw new AppException("Bạn không có quyền xem mã QR thanh toán của yêu cầu này", HttpStatus.FORBIDDEN);
        }

        if (request.getStatus() == PaymentRequestStatus.CANCELLED) {
            throw new AppException("Yêu cầu thanh toán đã bị hủy, không thể tạo mã QR", HttpStatus.CONFLICT);
        }

        User creditor = request.getCreditor();
        PaymentInfo paymentInfo = paymentInfoRepository.findByUserId(creditor.getId())
                .orElseThrow(() -> new AppException("Người thụ hưởng (" + creditor.getFullName() + ") chưa thiết lập tài khoản ngân hàng để tạo mã QR", HttpStatus.BAD_REQUEST));

        String description = request.getStatus() == PaymentRequestStatus.PENDING || request.getStatus() == PaymentRequestStatus.WAITING_APPROVE
                ? refreshTransferDescription(request, paymentInfo)
                : resolveTransferDescription(request, paymentInfo);
        String qrUrl = paymentInfo.buildQrUrl(request.getAmount(), description);

        PaymentRequestBreakdownResponse breakdown = parseBreakdownJson(request.getBreakdownJson());
        String transactionTitle = resolveTransactionTitle(request, breakdown);
        String groupName = request.getGroup() != null
                ? request.getGroup().getName()
                : (request.getTransaction() != null ? request.getTransaction().getGroup().getName() : "");

        return PaymentQrResponse.builder()
                .requestId(request.getId())
                .identify(transferIdentify(request, paymentInfo))
                .amount(request.getAmount())
                .originalAmount(request.getOriginalAmount())
                .nettedAmount(request.getNettedAmount())
                .breakdown(breakdown)
                .bankCode(paymentInfo.getBankCode())
                .accountNumber(paymentInfo.getAccountNumber())
                .accountHolderName(paymentInfo.getAccountHolderName())
                .description(description)
                .qrUrl(qrUrl)
                .status(request.getStatus())
                .transactionTitle(transactionTitle)
                .groupName(groupName)
                .creditorName(creditor.getFullName())
                .build();
    }

    @Transactional
    public PaymentRequestResponse confirmPayment(UUID requestId, CustomUserDetails currentUser) {
        PaymentRequest request = paymentRequestRepository.findById(requestId)
                .orElseThrow(() -> new AppException("Yêu cầu thanh toán không tồn tại", HttpStatus.NOT_FOUND));

        if (!request.getDebtor().getId().equals(currentUser.getId())) {
            throw new AppException("Chỉ người cần chuyển tiền mới có quyền xác nhận đã thanh toán", HttpStatus.FORBIDDEN);
        }

        if (request.getStatus() != PaymentRequestStatus.PENDING) {
            throw new AppException("Yêu cầu này không ở trạng thái chờ thanh toán (PENDING)", HttpStatus.BAD_REQUEST);
        }

        int nextCount = (request.getConfirmationCount() == null ? 0 : request.getConfirmationCount()) + 1;
        request.setConfirmationCount(nextCount);
        request.setStatus(PaymentRequestStatus.WAITING_APPROVE);
        request.setDebtorConfirmedAt(LocalDateTime.now());
        PaymentRequest saved = paymentRequestRepository.save(request);

        // Ghi nhận EmailOutbox báo cho chủ nợ (Creditor)
        try {
            String businessKey = "PAYMENT_CONFIRMED:" + saved.getId() + ":" + nextCount;
            String actionUrl = emailService.getDashboardUrl() + "/payment-requests/" + saved.getId();
            String txTitle = resolveTransactionTitle(saved);
            String message = "Người nợ (" + saved.getDebtor().getFullName() + ") vừa bấm xác nhận đã chuyển khoản cho khoản nợ \"" + txTitle + "\". Vui lòng kiểm tra tài khoản ngân hàng và duyệt nhận tiền.";
            String html = emailService.buildPaymentNotificationHtml(
                    "Xác Nhận Đã Chuyển Tiền",
                    saved.getCreditor().getFullName(),
                    message,
                    saved.getAmount(),
                    saved.getNote(),
                    "Kiểm Tra & Duyệt Thanh Toán",
                    actionUrl
            );

            if (allowsGroupEmail(saved, EmailType.PAYMENT_CONFIRMED)) emailOutboxService.recordOutbox(
                    EmailType.PAYMENT_CONFIRMED,
                    saved.getCreditor().getEmail(),
                    saved.getCreditor().getFullName(),
                    "Xác nhận chuyển tiền: " + txTitle,
                    html,
                    null,
                    businessKey,
                    LocalDate.now()
            );
        } catch (Exception e) {
            log.error("Lỗi khi ghi Outbox PAYMENT_CONFIRMED cho request {}: {}", saved.getId(), e.getMessage());
        }

        return mapToResponse(saved);
    }

    @Transactional
    public PaymentRequestResponse approvePayment(UUID requestId, CustomUserDetails currentUser) {
        PaymentRequest request = paymentRequestRepository.findById(requestId)
                .orElseThrow(() -> new AppException("Yêu cầu thanh toán không tồn tại", HttpStatus.NOT_FOUND));

        if (!request.getCreditor().getId().equals(currentUser.getId())) {
            throw new AppException("Chỉ người nhận tiền mới có quyền duyệt xác nhận đã nhận tiền", HttpStatus.FORBIDDEN);
        }

        if (request.getStatus() != PaymentRequestStatus.WAITING_APPROVE) {
            throw new AppException("Yêu cầu này chưa được người nợ bấm xác nhận chuyển tiền (WAITING_APPROVE)", HttpStatus.BAD_REQUEST);
        }

        return completePaymentInternal(request, "MANUAL");
    }

    @Transactional
    public PaymentRequestResponse completePaymentInternal(PaymentRequest request, String source) {
        LocalDateTime now = LocalDateTime.now();
        request.setStatus(PaymentRequestStatus.COMPLETED);
        request.setCompletedAt(now);
        PaymentRequest saved = paymentRequestRepository.save(request);

        // Đánh dấu tất cả TransactionSharingMember liên quan là đã thanh toán.
        // Một request cấn trừ có thể lưu share trong cả collection (join table)
        // và sharingMember (share chính). Không dùng else-if ở đây: collection
        // có thể tồn tại nhưng thiếu share chính do dữ liệu cũ hoặc join table
        // được tải không đầy đủ.
        List<TransactionSharingMember> paymentShares = new ArrayList<>();
        Set<UUID> paymentShareIds = new HashSet<>();
        if (request.getSharingMembers() != null) {
            for (TransactionSharingMember sm : request.getSharingMembers()) {
                if (sm != null && (sm.getId() == null || paymentShareIds.add(sm.getId()))) {
                    paymentShares.add(sm);
                }
            }
        }
        TransactionSharingMember primaryShare = request.getSharingMember();
        if (primaryShare != null && (primaryShare.getId() == null || paymentShareIds.add(primaryShare.getId()))) {
            paymentShares.add(primaryShare);
        }
        for (TransactionSharingMember sm : paymentShares) {
            sm.setIsPaid(true);
            sm.setPaidAt(now);
            sharingMemberRepository.save(sm);
        }

        // Cập nhật lại số dư công nợ của User và GroupMember
        Long amount = request.getAmount();
        User debtor = request.getDebtor();
        User creditor = request.getCreditor();
        Group group = request.getGroup() != null ? request.getGroup() : (request.getTransaction() != null ? request.getTransaction().getGroup() : null);

        debtor.setBalance(debtor.getBalance() + amount);
        creditor.setBalance(creditor.getBalance() - amount);
        userRepository.save(debtor);
        userRepository.save(creditor);

        if (group != null) {
            groupMemberRepository.findByGroupIdAndUserId(group.getId(), debtor.getId())
                    .ifPresent(gm -> {
                        gm.setBalance(gm.getBalance() + amount);
                        groupMemberRepository.save(gm);
                    });

            groupMemberRepository.findByGroupIdAndUserId(group.getId(), creditor.getId())
                    .ifPresent(gm -> {
                        gm.setBalance(gm.getBalance() - amount);
                        groupMemberRepository.save(gm);
                    });
        }

        // Luôn dọn dẹp các giao dịch điều chỉnh trung gian đang chờ request này hoàn tất
        cleanUpInterimAdjustments(saved.getId());

        // Cấn trừ đa phương: tạo giao dịch tạm theo kế hoạch đã lưu lúc chốt sao kê
        PaymentRequestBreakdownResponse breakdown = parseBreakdownJson(saved.getBreakdownJson());
        if (breakdown != null) {
            createPlannedInterimAdjustments(saved, breakdown);
        }

        // Ghi nhận EmailOutbox báo cho người nợ (Debtor)
        try {
            String businessKey = "PAYMENT_APPROVED:" + saved.getId() + ":" + saved.getVersion();
            String actionUrl = emailService.getDashboardUrl() + "/payment-requests/" + saved.getId();
            String txTitle = resolveTransactionTitle(saved);
            String message = "SEPAY_WEBHOOK".equalsIgnoreCase(source)
                    ? "Hệ thống SePay đã tự động xác nhận giao dịch chuyển khoản cho \"" + txTitle + "\". Khoản nợ đã được hoàn tất thành công."
                    : "ADMIN".equalsIgnoreCase(source)
                    ? "Quản trị viên đã xác nhận khoản thanh toán cho \"" + txTitle + "\". Khoản nợ đã được hoàn tất thành công."
                    : "Chủ nợ (" + saved.getCreditor().getFullName() + ") đã xác nhận nhận tiền cho \"" + txTitle + "\". Khoản nợ đã được hoàn tất thành công.";
            String html = emailService.buildPaymentNotificationHtml(
                    "Thanh Toán Đã Được Duyệt Thành Công",
                    saved.getDebtor().getFullName(),
                    message,
                    saved.getAmount(),
                    saved.getNote(),
                    "Xem Chi Tiết Yêu Cầu",
                    actionUrl
            );

            if (allowsGroupEmail(saved, EmailType.PAYMENT_APPROVED)) emailOutboxService.recordOutbox(
                    EmailType.PAYMENT_APPROVED,
                    saved.getDebtor().getEmail(),
                    saved.getDebtor().getFullName(),
                    "Khoản nợ đã hoàn tất: " + txTitle,
                    html,
                    null,
                    businessKey,
                    LocalDate.now()
            );
        } catch (Exception e) {
            log.error("Lỗi khi ghi Outbox PAYMENT_APPROVED cho request {}: {}", saved.getId(), e.getMessage());
        }

        return mapToResponse(saved);
    }

    @Transactional
    public PaymentRequestResponse rejectPayment(UUID requestId, CustomUserDetails currentUser) {
        PaymentRequest request = paymentRequestRepository.findById(requestId)
                .orElseThrow(() -> new AppException("Yêu cầu thanh toán không tồn tại", HttpStatus.NOT_FOUND));

        if (!request.getCreditor().getId().equals(currentUser.getId())) {
            throw new AppException("Chỉ người nhận tiền mới có quyền từ chối / yêu cầu thanh toán lại", HttpStatus.FORBIDDEN);
        }

        if (request.getStatus() != PaymentRequestStatus.WAITING_APPROVE) {
            throw new AppException("Chỉ có thể từ chối khi yêu cầu đang ở trạng thái chờ duyệt (WAITING_APPROVE)", HttpStatus.BAD_REQUEST);
        }

        int nextRejection = (request.getRejectionCount() == null ? 0 : request.getRejectionCount()) + 1;
        request.setRejectionCount(nextRejection);
        request.setStatus(PaymentRequestStatus.PENDING);
        request.setDebtorConfirmedAt(null);
        PaymentRequest saved = paymentRequestRepository.save(request);

        // Ghi nhận EmailOutbox báo cho người nợ (Debtor)
        try {
            String businessKey = "PAYMENT_REJECTED:" + saved.getId() + ":" + nextRejection;
            String actionUrl = emailService.getDashboardUrl() + "/payment-requests/" + saved.getId();
            String txTitle = resolveTransactionTitle(saved);
            String message = "Chủ nợ (" + saved.getCreditor().getFullName() + ") đã từ chối xác nhận nhận tiền cho \"" + txTitle + "\". Vui lòng kiểm tra lại giao dịch hoặc chuyển khoản lại.";
            String html = emailService.buildPaymentNotificationHtml(
                    "Yêu Cầu Thanh Toán Bị Từ Chối",
                    saved.getDebtor().getFullName(),
                    message,
                    saved.getAmount(),
                    saved.getNote(),
                    "Thanh Toán Lại",
                    actionUrl
            );

            if (allowsGroupEmail(saved, EmailType.PAYMENT_REJECTED)) emailOutboxService.recordOutbox(
                    EmailType.PAYMENT_REJECTED,
                    saved.getDebtor().getEmail(),
                    saved.getDebtor().getFullName(),
                    "Yêu cầu thanh toán chưa được duyệt: " + txTitle,
                    html,
                    null,
                    businessKey,
                    LocalDate.now()
            );
        } catch (Exception e) {
            log.error("Lỗi khi ghi Outbox PAYMENT_REJECTED cho request {}: {}", saved.getId(), e.getMessage());
        }

        return mapToResponse(saved);
    }

    @Transactional(readOnly = true)
    public PaymentRequestResponse getPaymentRequestDetail(UUID requestId, CustomUserDetails currentUser) {
        PaymentRequest request = paymentRequestRepository.findById(requestId)
                .orElseThrow(() -> new AppException("Yêu cầu thanh toán không tồn tại", HttpStatus.NOT_FOUND));

        boolean isAdmin = currentUser.getUser().getRole() == Role.ADMIN;
        boolean isParty = request.getDebtor().getId().equals(currentUser.getId()) || request.getCreditor().getId().equals(currentUser.getId());

        if (!isAdmin && !isParty) {
            throw new AppException("Bạn không có quyền truy cập yêu cầu thanh toán này", HttpStatus.FORBIDDEN);
        }

        return mapToResponse(request);
    }

    private PaymentRequestResponse mapToResponse(PaymentRequest pr) {
        User debtor = pr.getDebtor();
        User creditor = pr.getCreditor();

        UserResponse debtorRes = UserResponse.builder()
                .id(debtor.getId())
                .email(debtor.getEmail())
                .fullName(debtor.getFullName())
                .role(debtor.getRole())
                .balance(debtor.getBalance())
                .build();

        UserResponse creditorRes = UserResponse.builder()
                .id(creditor.getId())
                .email(creditor.getEmail())
                .fullName(creditor.getFullName())
                .role(creditor.getRole())
                .balance(creditor.getBalance())
                .build();

        PaymentInfo paymentInfo = paymentInfoRepository.findByUserId(creditor.getId()).orElse(null);
        String description = resolveTransferDescription(pr, paymentInfo);
        String qrUrl = paymentInfo != null ? paymentInfo.buildQrUrl(pr.getAmount(), description) : null;

        PaymentRequestBreakdownResponse breakdown = parseBreakdownJson(pr.getBreakdownJson());
        UUID transactionId = pr.getTransaction() != null ? pr.getTransaction().getId() : null;
        String transactionTitle = resolveTransactionTitle(pr, breakdown);
        String periodTitle = breakdown != null ? breakdown.getPeriodTitle() : null;

        UUID groupId = pr.getGroup() != null ? pr.getGroup().getId() : (pr.getTransaction() != null ? pr.getTransaction().getGroup().getId() : null);
        String groupName = pr.getGroup() != null ? pr.getGroup().getName() : (pr.getTransaction() != null ? pr.getTransaction().getGroup().getName() : null);

        return PaymentRequestResponse.builder()
                .id(pr.getId())
                .groupId(groupId)
                .groupName(groupName)
                .transactionId(transactionId)
                .transactionTitle(transactionTitle)
                .periodTitle(periodTitle)
                .debtor(debtorRes)
                .creditor(creditorRes)
                .amount(pr.getAmount())
                .originalAmount(pr.getOriginalAmount())
                .nettedAmount(pr.getNettedAmount())
                .breakdown(breakdown)
                .status(pr.getStatus())
                .identify(transferIdentify(pr, paymentInfo))
                .note(description)
                .qrUrl(qrUrl)
                .debtorConfirmedAt(pr.getDebtorConfirmedAt())
                .completedAt(pr.getCompletedAt())
                .createdAt(pr.getCreatedAt())
                .build();
    }

    public PaymentRequestBreakdownResponse parseBreakdownJson(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return objectMapper.readValue(json, PaymentRequestBreakdownResponse.class);
        } catch (Exception e) {
            log.warn("Không thể parse breakdownJson: {}", e.getMessage());
            return null;
        }
    }

    public String generateUniqueIdentify() {
        for (int i = 0; i < 20; i++) {
            String candidate = PaymentDescriptionUtil.buildIdentify();
            if (!paymentRequestRepository.existsByIdentify(candidate)) {
                return candidate;
            }
        }
        return "SEVQR" + (System.currentTimeMillis() % 90000 + 10000);
    }

    private static final Pattern PAYMENT_CODE_REGEX = Pattern.compile("(?:B)?((?:SEVQR|SHARE)\\d{5})", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRANSFER_CODE_PREFIX = Pattern.compile("^\\s*" + PAYMENT_CODE_REGEX.pattern() + "\\s+", PAYMENT_CODE_REGEX.flags());

    String transferIdentify(PaymentRequest request, PaymentInfo creditorInfo) {
        String identify = request.getIdentify();
        return creditorInfo != null && creditorInfo.hasSepayApiKey() && identify != null && !identify.isBlank()
                ? identify.trim()
                : null;
    }

    String resolveTransferDescription(PaymentRequest request, PaymentInfo creditorInfo) {
        String identify = transferIdentify(request, creditorInfo);
        String note = request.getNote();
        if (note == null || note.isBlank()) {
            return PaymentDescriptionUtil.buildTransferDescriptionWithIdentify(identify, resolveDebtorName(request.getDebtor()));
        }
        String plainNote = TRANSFER_CODE_PREFIX.matcher(note).replaceFirst("");
        return identify == null ? plainNote : identify + " " + plainNote;
    }

    String refreshTransferDescription(PaymentRequest request, PaymentInfo creditorInfo) {
        if (creditorInfo != null && creditorInfo.hasSepayApiKey() && transferIdentify(request, creditorInfo) == null) {
            request.setIdentify(generateUniqueIdentify());
        }
        String description = request.getStatus() == PaymentRequestStatus.PENDING
                ? PaymentDescriptionUtil.buildTransferDescriptionWithIdentify(transferIdentify(request, creditorInfo), resolveDebtorName(request.getDebtor()))
                : resolveTransferDescription(request, creditorInfo);
        request.setNote(description);
        return description;
    }

    public String extractIdentify(SepayWebhookPayload payload) {
        if (payload == null) {
            return null;
        }
        if (payload.getCode() != null) {
            Matcher m = PAYMENT_CODE_REGEX.matcher(payload.getCode());
            if (m.find()) {
                return (m.group(1) != null ? m.group(1) : m.group()).toUpperCase();
            }
        }
        if (payload.getContent() != null) {
            Matcher m = PAYMENT_CODE_REGEX.matcher(payload.getContent());
            if (m.find()) {
                return (m.group(1) != null ? m.group(1) : m.group()).toUpperCase();
            }
        }
        if (payload.getDescription() != null) {
            Matcher m = PAYMENT_CODE_REGEX.matcher(payload.getDescription());
            if (m.find()) {
                return (m.group(1) != null ? m.group(1) : m.group()).toUpperCase();
            }
        }
        return null;
    }

    private boolean verifyApiKey(String authHeader, String xApiKey, String expectedKey) {
        if (expectedKey == null || expectedKey.isBlank()) {
            return false;
        }
        String expected = expectedKey.trim();
        if (xApiKey != null && xApiKey.trim().equals(expected)) {
            return true;
        }
        if (authHeader != null) {
            String token = authHeader.replaceFirst("(?i)^(Apikey|Bearer)\\s+", "").trim();
            if (token.equals(expected)) {
                return true;
            }
        }
        return false;
    }

    @Transactional
    public Map<String, Object> processSepayWebhook(SepayWebhookPayload payload, String authHeader, String xApiKey) {
        if (payload == null) {
            return Map.of("success", false, "message", "Payload SePay không được để trống");
        }

        if (payload.getTransferType() != null && !"in".equalsIgnoreCase(payload.getTransferType().trim())) {
            log.info("Bỏ qua SePay Webhook vì transferType != 'in' ({})", payload.getTransferType());
            return Map.of("success", true, "message", "Bỏ qua giao dịch không phải chuyển khoản vào (in)");
        }

        String identify = extractIdentify(payload);
        if (identify == null) {
            log.warn("Không tìm thấy mã identify trong payload SePay: code={}, content={}", payload.getCode(), payload.getContent());
            return Map.of("success", false, "message", "Không tìm thấy mã định danh trong nội dung giao dịch");
        }

        PaymentRequest request = paymentRequestRepository.findByIdentify(identify)
                .or(() -> paymentRequestRepository.findByIdentify("B" + identify))
                .orElse(null);
        if (request == null) {
            log.warn("Không tìm thấy PaymentRequest tương ứng với identify={}", identify);
            return Map.of("success", false, "message", "Không tìm thấy yêu cầu thanh toán với mã: " + identify);
        }

        if (request.getStatus() == PaymentRequestStatus.CANCELLED) {
            // Tiền về cho yêu cầu đã hủy: không tự hoàn tất, admin xử lý tay (hoàn tiền hoặc ghi nhận).
            log.warn("Nhận chuyển khoản cho PaymentRequest đã hủy {} (identify={}, amount={})",
                    request.getId(), identify, payload.getTransferAmount());
            return Map.of("success", false, "message", "Yêu cầu thanh toán đã bị hủy; cần quản trị viên xử lý",
                    "paymentRequestId", request.getId().toString());
        }

        if (request.getStatus() == PaymentRequestStatus.COMPLETED) {
            log.info("PaymentRequest {} (identify={}) đã hoàn tất trước đó", request.getId(), identify);
            return Map.of("success", true, "message", "Giao dịch đã được hoàn tất trước đó", "paymentRequestId", request.getId().toString());
        }

        PaymentInfo creditorInfo = paymentInfoRepository.findByUserId(request.getCreditor().getId()).orElse(null);
        if (creditorInfo == null || !creditorInfo.hasSepayApiKey()) {
            log.warn("Chủ nợ {} chưa thiết lập SePay API Key", request.getCreditor().getFullName());
            return Map.of("success", false, "message", "Chủ nợ chưa cấu hình SePay API Key để tự động duyệt");
        }

        String expectedKey = creditorInfo.getSepayApiKey().trim();
        boolean authorized = verifyApiKey(authHeader, xApiKey, expectedKey);
        if (!authorized) {
            log.warn("SePay Webhook xác thực API Key thất bại cho identify={}", identify);
            return Map.of("success", false, "message", "Xác thực API Key SePay không hợp lệ");
        }

        if (payload.getTransferAmount() != null && payload.getTransferAmount() < request.getAmount()) {
            log.warn("Số tiền chuyển {} nhỏ hơn yêu cầu {} (identify={})", payload.getTransferAmount(), request.getAmount(), identify);
            return Map.of("success", false, "message", "Số tiền chuyển khoản không đủ: " + payload.getTransferAmount() + " < " + request.getAmount());
        }

        completePaymentInternal(request, "SEPAY_WEBHOOK");
        log.info("Duyệt tự động thành công PaymentRequest {} qua SePay Webhook (identify={})", request.getId(), identify);

        return Map.of(
                "success", true,
                "message", "Duyệt thanh toán tự động thành công qua SePay",
                "paymentRequestId", request.getId().toString(),
                "identify", identify
        );
    }

    public String resolveDebtorName(User debtor) {
        if (debtor == null) {
            return "NGUOI DUNG";
        }
        return paymentInfoRepository.findByUserId(debtor.getId())
                .map(PaymentInfo::getAccountHolderName)
                .filter(name -> name != null && !name.isBlank())
                .orElse(debtor.getFullName());
    }

    /**
     * Cấn trừ đa phương chuyển một phần, phần lẻ không khớp nguyên bill: yêu cầu nào hoàn tất trước thì
     * tạo giao dịch tạm gắn với yêu cầu đối ứng, để số dư suy ra từ bill UNPAID khớp thực tế.
     * Giao dịch tạm tự xóa khi yêu cầu đối ứng hoàn tất (cleanUpInterimAdjustments).
     */
    public void createPlannedInterimAdjustments(PaymentRequest saved, PaymentRequestBreakdownResponse breakdown) {
        if (breakdown.getInterimPlans() == null) return;
        Group group = saved.getGroup() != null ? saved.getGroup()
                : (saved.getTransaction() != null ? saved.getTransaction().getGroup() : null);
        if (group == null) return;
        for (PaymentRequestBreakdownResponse.InterimPlan plan : breakdown.getInterimPlans()) {
            if (plan.getCounterpartPaymentRequestId() == null || plan.getAmount() == null || plan.getAmount() <= 0) continue;
            PaymentRequest counterpart = paymentRequestRepository.findById(plan.getCounterpartPaymentRequestId()).orElse(null);
            // Đối ứng đã hoàn tất hoặc đã hủy: không còn ai để tự xóa giao dịch tạm.
            if (counterpart == null || counterpart.getStatus() == PaymentRequestStatus.COMPLETED
                    || counterpart.getStatus() == PaymentRequestStatus.CANCELLED) continue;
            User payer = plan.getPayerId() != null ? userRepository.findById(plan.getPayerId()).orElse(null) : null;
            User debtor = plan.getDebtorId() != null ? userRepository.findById(plan.getDebtorId()).orElse(null) : null;
            if (payer == null || debtor == null) continue;
            createInterimAdjustment(group, counterpart.getId(), plan.getAmount(), payer, debtor, plan.getTitle());
        }
    }

    private boolean allowsGroupEmail(PaymentRequest pr, EmailType type) {
        Group g = pr.getGroup() != null ? pr.getGroup() : (pr.getTransaction() != null ? pr.getTransaction().getGroup() : null);
        return g == null || g.allowsEmail(type);
    }

    /** Giao dịch tạm "debtor nợ payer amount", tự xóa khi request {@code relatedPaymentRequestId} hoàn tất. */
    public void createInterimAdjustment(Group group, UUID relatedPaymentRequestId, long amount,
                                        User payer, User debtor, String title) {
        Transaction interimTx = transactionRepository.save(Transaction.builder()
                .title(title != null ? title : "[Cấn trừ sao kê] Điều chỉnh tạm")
                .totalAmount(amount)
                .payer(payer)
                .group(group)
                .isAdjustment(true)
                .adjustmentType("NETTING_INTERIM")
                .relatedPaymentRequestId(relatedPaymentRequestId)
                .build());
        sharingMemberRepository.save(TransactionSharingMember.builder()
                .transaction(interimTx)
                .user(debtor)
                .shareAmount(amount)
                .isPaid(false)
                .build());
        log.info("Đã tạo giao dịch điều chỉnh tạm {} ({}đ), tự xóa khi request {} hoàn tất",
                interimTx.getId(), amount, relatedPaymentRequestId);
    }

    private void cleanUpInterimAdjustments(UUID paymentRequestId) {
        if (paymentRequestId == null) return;
        try {
            List<Transaction> interimTxs = transactionRepository.findByRelatedPaymentRequestId(paymentRequestId);
            if (interimTxs != null && !interimTxs.isEmpty()) {
                for (Transaction itx : interimTxs) {
                    sharingMemberRepository.deleteByTransactionId(itx.getId());
                    transactionRepository.delete(itx);
                    log.info("Tự động xóa giao dịch điều chỉnh trung gian {} (loại: {}) gắn với PaymentRequest {}",
                            itx.getId(), itx.getAdjustmentType(), paymentRequestId);
                }
            }
        } catch (Exception e) {
            log.error("Lỗi khi dọn dẹp giao dịch điều chỉnh trung gian cho request {}: {}", paymentRequestId, e.getMessage());
        }
    }
}
