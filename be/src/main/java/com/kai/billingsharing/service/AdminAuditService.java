package com.kai.billingsharing.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kai.billingsharing.entity.AdminAuditLog;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.AdminAuditLogRepository;
import com.kai.billingsharing.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAuditService {
    private final AdminAuditLogRepository logs;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    /** Bắt buộc có lý do cho mọi thao tác admin làm thay đổi tiền hoặc trạng thái thanh toán. */
    public static String requireReason(String reason) {
        if (reason == null || reason.trim().length() < 3)
            throw new AppException("Vui lòng nhập lý do (ít nhất 3 ký tự)", HttpStatus.BAD_REQUEST);
        if (reason.trim().length() > 1000)
            throw new AppException("Lý do tối đa 1000 ký tự", HttpStatus.BAD_REQUEST);
        return reason.trim();
    }

    /** Ghi trong cùng transaction với thao tác: thao tác rollback thì nhật ký cũng rollback. */
    @Transactional
    public void record(String action, String targetType, Object targetId, String reason, Map<String, ?> detail) {
        String json = null;
        if (detail != null && !detail.isEmpty()) {
            try {
                json = objectMapper.writeValueAsString(detail);
            } catch (Exception e) {
                json = String.valueOf(detail);
            }
        }
        UUID actorId = null;
        String actorName = "system";
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null) {
            actorName = auth.getName();
            if (auth.getPrincipal() instanceof CustomUserDetails user) {
                actorId = user.getId();
                actorName = user.getUser().getFullName() + " <" + user.getUser().getEmail() + ">";
            }
        }
        logs.save(AdminAuditLog.builder()
                .actorId(actorId)
                .actorName(actorName)
                .action(action)
                .targetType(targetType)
                .targetId(targetId != null ? targetId.toString() : null)
                .reason(reason)
                .detailJson(json)
                .build());
    }

    @Transactional(readOnly = true)
    public Page<AdminAuditLog> list(String targetId, String action, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size);
        if (targetId != null && !targetId.isBlank()) return logs.findByTargetIdOrderByCreatedAtDescIdDesc(targetId.trim(), pageable);
        if (action != null && !action.isBlank()) return logs.findByActionOrderByCreatedAtDescIdDesc(action.trim(), pageable);
        return logs.findAllByOrderByCreatedAtDescIdDesc(pageable);
    }
}
