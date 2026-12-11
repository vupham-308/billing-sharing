package com.kai.billingsharing.controller;

import com.kai.billingsharing.dto.response.PageResponse;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.service.AdminUserService;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminUserController {
    private final AdminUserService service;

    public record ActiveRequest(boolean active, @Size(max = 1000) String reason) {}

    @GetMapping
    public PageResponse<AdminUserService.Row> list(@RequestParam(required = false) String search,
                                                   @RequestParam(required = false) Boolean active,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100)
            throw new AppException("Trang phải >= 0 và số dòng mỗi trang từ 1 đến 100", HttpStatus.BAD_REQUEST);
        return service.list(search, active, page, size);
    }

    @GetMapping("/{id}")
    public AdminUserService.Detail detail(@PathVariable UUID id) {
        return service.detail(id);
    }

    @PostMapping("/{id}/active")
    public AdminUserService.Row setActive(@PathVariable UUID id, @RequestBody ActiveRequest request) {
        return service.setActive(id, request.active(), request.reason());
    }
}
