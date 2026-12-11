package com.kai.billingsharing.service;

import com.kai.billingsharing.dto.response.PageResponse;
import com.kai.billingsharing.entity.*;
import com.kai.billingsharing.entity.enums.Role;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.*;
import com.kai.billingsharing.security.CustomUserDetails;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AdminUserService {
    private final UserRepository users;
    private final GroupMemberRepository members;
    private final PaymentInfoRepository paymentInfos;
    private final AdminTransactionService transactionService;
    private final AdminAuditService audit;

    public record Row(UUID id, String fullName, String email, String role, boolean isActive, long storedBalance,
                      long derivedBalance, int groupCount, boolean hasBankInfo, boolean hasSepayKey,
                      LocalDateTime createdAt) {}

    public record Membership(UUID groupId, String groupName, long storedBalance, long derivedBalance,
                             LocalDateTime joinedAt) {}

    public record Detail(Row user, String bankName, String accountNumberMasked, String accountHolderName,
                         List<Membership> memberships) {}

    @Transactional(readOnly = true)
    public PageResponse<Row> list(String search, Boolean active, int page, int size) {
        Specification<User> filter = (root, query, cb) -> {
            List<Predicate> conditions = new ArrayList<>();
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
                conditions.add(cb.or(cb.like(cb.lower(root.get("fullName")), pattern, '\\'),
                        cb.like(cb.lower(root.get("email")), pattern, '\\')));
            }
            if (active != null) conditions.add(active ? cb.isTrue(root.get("isActive"))
                    : cb.or(cb.isFalse(root.get("isActive")), cb.isNull(root.get("isActive"))));
            return cb.and(conditions.toArray(new Predicate[0]));
        };
        var result = users.findAll(filter, PageRequest.of(page, size, Sort.by("fullName", "id")));
        var derived = transactionService.deriveBalances(result.getContent().stream().map(User::getId).toList());
        return PageResponse.of(result, result.getContent().stream().map(u -> row(u, derived)).toList());
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID id) {
        User user = find(id);
        var derived = transactionService.deriveBalances(List.of(id));
        List<Membership> memberships = members.findByUserId(id).stream()
                .map(m -> new Membership(m.getGroup().getId(), m.getGroup().getName(),
                        m.getBalance() != null ? m.getBalance() : 0L, derived.member(m.getGroup().getId(), id), m.getJoinedAt()))
                .sorted(Comparator.comparing(Membership::groupName, Comparator.nullsLast(String::compareTo)))
                .toList();
        PaymentInfo info = paymentInfos.findByUserId(id).orElse(null);
        return new Detail(row(user, derived),
                info != null ? info.getBankName() : null,
                info != null ? mask(info.getAccountNumber()) : null,
                info != null ? info.getAccountHolderName() : null,
                memberships);
    }

    @Transactional
    public Row setActive(UUID id, boolean active, String reason) {
        String why = AdminAuditService.requireReason(reason);
        User user = find(id);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (!active && auth != null && auth.getPrincipal() instanceof CustomUserDetails me && me.getId().equals(id))
            throw new AppException("Không thể tự khóa tài khoản của chính mình", HttpStatus.BAD_REQUEST);
        if (!active && user.getRole() == Role.ADMIN)
            throw new AppException("Không thể khóa tài khoản quản trị viên", HttpStatus.BAD_REQUEST);
        boolean previous = Boolean.TRUE.equals(user.getIsActive());
        user.setIsActive(active);
        audit.record(active ? "USER_UNLOCK" : "USER_LOCK", "USER", id, why,
                Map.of("user", user.getFullName() + " <" + user.getEmail() + ">", "previousActive", previous));
        return row(user, transactionService.deriveBalances(List.of(id)));
    }

    private Row row(User u, AdminTransactionService.DerivedBalances derived) {
        PaymentInfo info = paymentInfos.findByUserId(u.getId()).orElse(null);
        return new Row(u.getId(), u.getFullName(), u.getEmail(), u.getRole() != null ? u.getRole().name() : null,
                Boolean.TRUE.equals(u.getIsActive()), u.getBalance() != null ? u.getBalance() : 0L,
                derived.user(u.getId()), members.findByUserId(u.getId()).size(),
                info != null && info.getAccountNumber() != null && !info.getAccountNumber().isBlank(),
                info != null && info.getSepayApiKey() != null && !info.getSepayApiKey().isBlank(),
                u.getCreatedAt());
    }

    private static String mask(String account) {
        if (account == null || account.length() <= 4) return account;
        return "•".repeat(Math.min(6, account.length() - 4)) + account.substring(account.length() - 4);
    }

    private User find(UUID id) {
        return users.findById(id).orElseThrow(() -> new AppException("Người dùng không tồn tại", HttpStatus.NOT_FOUND));
    }
}
