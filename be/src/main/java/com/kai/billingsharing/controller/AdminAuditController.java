package com.kai.billingsharing.controller;

import com.kai.billingsharing.entity.AdminAuditLog;
import com.kai.billingsharing.dto.response.PageResponse;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.service.AdminAuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminAuditController {
    private final AdminAuditService service;

    @GetMapping
    public PageResponse<AdminAuditLog> list(@RequestParam(required = false) String targetId,
                                            @RequestParam(required = false) String action,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "30") int size) {
        if (page < 0 || size < 1 || size > 100)
            throw new AppException("Trang phải >= 0 và số dòng mỗi trang từ 1 đến 100", HttpStatus.BAD_REQUEST);
        var result = service.list(targetId, action, page, size);
        return PageResponse.of(result, result.getContent());
    }
}
