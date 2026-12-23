package com.kai.billingsharing.service;

import com.kai.billingsharing.dto.request.AddMemberRequest;
import com.kai.billingsharing.dto.request.CreateGroupRequest;
import com.kai.billingsharing.dto.request.UpdateGroupSettlementRequest;
import com.kai.billingsharing.dto.response.GroupDetailResponse;
import com.kai.billingsharing.dto.response.GroupMemberResponse;
import com.kai.billingsharing.dto.response.GroupResponse;
import com.kai.billingsharing.dto.response.UserResponse;
import com.kai.billingsharing.entity.Group;
import com.kai.billingsharing.entity.GroupMember;
import com.kai.billingsharing.entity.User;
import com.kai.billingsharing.entity.TransactionSharingMember;
import com.kai.billingsharing.entity.enums.Role;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.GroupMemberRepository;
import com.kai.billingsharing.repository.GroupRepository;
import com.kai.billingsharing.repository.UserRepository;
import com.kai.billingsharing.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class GroupService {

    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;

    @Transactional
    public GroupResponse createGroup(CreateGroupRequest request, CustomUserDetails currentUser) {
        User creator = currentUser.getUser();
        boolean autoSettle = !Boolean.FALSE.equals(request.getAutoSettleMonthly());
        List<Integer> summaryDays = resolveSummaryDays(request.getSummaryDayOfMonth(), autoSettle, List.of(25));

        Group group = Group.builder()
                .name(request.getName().trim())
                .summaryDayOfMonth(summaryDays)
                .autoSettleMonthly(autoSettle)
                .createdBy(creator)
                .build();

        Group savedGroup = groupRepository.save(group);

        // Tự động thêm người tạo nhóm làm thành viên đầu tiên
        GroupMember creatorMember = GroupMember.builder()
                .group(savedGroup)
                .user(creator)
                .balance(0L)
                .build();
        groupMemberRepository.save(creatorMember);

        return GroupResponse.builder()
                .id(savedGroup.getId())
                .name(savedGroup.getName())
                .summaryDayOfMonth(savedGroup.getSummaryDayOfMonth())
                .autoSettleMonthly(savedGroup.isAutoSettleEnabled())
                .createdById(creator.getId())
                .createdByName(creator.getFullName())
                .myBalanceInGroup(0L)
                .memberCount(1L)
                .members(List.of(GroupMemberResponse.builder()
                        .id(creatorMember.getId())
                        .userId(creator.getId())
                        .email(creator.getEmail())
                        .fullName(creator.getFullName())
                        .balance(0L)
                        .joinedAt(creatorMember.getJoinedAt())
                        .build()))
                .createdAt(savedGroup.getCreatedAt())
                .build();
    }

    @Transactional
    public GroupResponse updateSettlementSettings(
            UUID groupId,
            UpdateGroupSettlementRequest request,
            CustomUserDetails currentUser
    ) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", HttpStatus.NOT_FOUND));

        if (group.getCreatedBy() == null || !group.getCreatedBy().getId().equals(currentUser.getId())) {
            throw new AppException("Chỉ trưởng nhóm mới có quyền chỉnh sửa cài đặt tất toán", HttpStatus.FORBIDDEN);
        }

        boolean autoSettle = !Boolean.FALSE.equals(request.getAutoSettleMonthly());
        List<Integer> fallbackDays = (group.getSummaryDayOfMonth() != null && !group.getSummaryDayOfMonth().isEmpty())
                ? group.getSummaryDayOfMonth()
                : List.of(25);
        List<Integer> summaryDays = resolveSummaryDays(
                request.getSummaryDayOfMonth(),
                autoSettle,
                fallbackDays
        );

        group.setAutoSettleMonthly(autoSettle);
        if (autoSettle || (request.getSummaryDayOfMonth() != null && !request.getSummaryDayOfMonth().isEmpty())) {
            group.setSummaryDayOfMonth(new java.util.ArrayList<>(summaryDays));
        }

        Group saved = groupRepository.save(group);
        return buildGroupResponse(saved, currentUser.getId());
    }

    @Transactional
    public GroupResponse updateEmailSettings(UUID groupId, java.util.Set<com.kai.billingsharing.entity.enums.EmailType> disabled, CustomUserDetails user) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", HttpStatus.NOT_FOUND));
        if (!group.getCreatedBy().getId().equals(user.getId()))
            throw new AppException("Chỉ trưởng nhóm mới có quyền chỉnh sửa email", HttpStatus.FORBIDDEN);
        var allowed = java.util.EnumSet.of(com.kai.billingsharing.entity.enums.EmailType.INVOICE_DIGEST,
                com.kai.billingsharing.entity.enums.EmailType.STATEMENT, com.kai.billingsharing.entity.enums.EmailType.DEBT_REMINDER,
                com.kai.billingsharing.entity.enums.EmailType.PAYMENT_CONFIRMED, com.kai.billingsharing.entity.enums.EmailType.PAYMENT_APPROVED,
                com.kai.billingsharing.entity.enums.EmailType.PAYMENT_REJECTED, com.kai.billingsharing.entity.enums.EmailType.PAYMENT_CANCELLED);
        if (disabled == null || !allowed.containsAll(disabled))
            throw new AppException("Loại email nhóm không hợp lệ", HttpStatus.BAD_REQUEST);
        group.setDisabledEmailTypes(new java.util.HashSet<>(disabled));
        return buildGroupResponse(groupRepository.save(group), user.getId());
    }

    private final com.kai.billingsharing.repository.PaymentRequestRepository paymentRequests;
    private final com.kai.billingsharing.repository.TransactionSharingMemberRepository transactionShares;

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.SERIALIZABLE)
    public void deleteGroup(UUID groupId, CustomUserDetails user) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", HttpStatus.NOT_FOUND));
        if (!group.getCreatedBy().getId().equals(user.getId()))
            throw new AppException("Chỉ trưởng nhóm mới có quyền xóa nhóm", HttpStatus.FORBIDDEN);
        if (!paymentRequests.findActiveRequestsByGroupId(groupId, List.of(
                com.kai.billingsharing.entity.enums.PaymentRequestStatus.PENDING,
                com.kai.billingsharing.entity.enums.PaymentRequestStatus.WAITING_APPROVE)).isEmpty()
                || transactionShares.findByTransactionGroupIdAndIsPaidFalse(groupId).stream()
                    .anyMatch(s -> !s.getUser().getId().equals(s.getTransaction().getPayer().getId()))
                || groupMemberRepository.findByGroupId(groupId).stream().anyMatch(m -> m.getBalance() != null && m.getBalance() != 0L))
            throw new AppException("Chỉ có thể xóa nhóm khi đã hoàn tất mọi thanh toán và không còn công nợ", HttpStatus.CONFLICT);
        group.setDeletedAt(java.time.LocalDateTime.now());
        groupRepository.save(group);
    }

    @Transactional
    public GroupResponse renameGroup(UUID groupId, String name, CustomUserDetails user) {
        Group group = requireGroupLeader(groupId, user);
        group.setName(name.trim());
        return buildGroupResponse(groupRepository.save(group), user.getId());
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.SERIALIZABLE)
    public void removeMember(UUID groupId, UUID userId, CustomUserDetails user) {
        Group group = requireGroupLeader(groupId, user);
        if (group.getCreatedBy().getId().equals(userId)) {
            throw new AppException("Không thể xóa trưởng nhóm khỏi nhóm", HttpStatus.CONFLICT);
        }
        GroupMember member = groupMemberRepository.findByGroupIdAndUserId(groupId, userId)
                .orElseThrow(() -> new AppException("Thành viên không thuộc nhóm", HttpStatus.NOT_FOUND));
        boolean hasOutstandingShares = transactionShares.findByTransactionGroupIdAndIsPaidFalse(groupId).stream()
                .anyMatch(share -> {
                    UUID payerId = share.getTransaction().getPayer().getId();
                    UUID debtorId = share.getUser().getId();
                    return !payerId.equals(debtorId) && (userId.equals(payerId) || userId.equals(debtorId));
                });
        boolean hasPendingPayments = paymentRequests.findActiveRequestsByGroupId(groupId, List.of(
                        com.kai.billingsharing.entity.enums.PaymentRequestStatus.PENDING,
                        com.kai.billingsharing.entity.enums.PaymentRequestStatus.WAITING_APPROVE)).stream()
                .anyMatch(request -> userId.equals(request.getDebtor().getId()) || userId.equals(request.getCreditor().getId())
                        || request.getSharingMembers().stream().anyMatch(share -> involvesUser(share, userId))
                        || (request.getSharingMember() != null && involvesUser(request.getSharingMember(), userId)));
        if ((member.getBalance() != null && member.getBalance() != 0) || hasOutstandingShares || hasPendingPayments) {
            throw new AppException("Thành viên vẫn còn công nợ hoặc thanh toán đang chờ trong nhóm", HttpStatus.CONFLICT);
        }
        groupMemberRepository.delete(member);
    }

    private boolean involvesUser(TransactionSharingMember share, UUID userId) {
        return userId.equals(share.getUser().getId()) || userId.equals(share.getTransaction().getPayer().getId());
    }

    private Group requireGroupLeader(UUID groupId, CustomUserDetails user) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", HttpStatus.NOT_FOUND));
        if (!group.getCreatedBy().getId().equals(user.getId())) {
            throw new AppException("Chỉ trưởng nhóm mới có quyền thực hiện thao tác này", HttpStatus.FORBIDDEN);
        }
        return group;
    }

    private List<Integer> resolveSummaryDays(List<Integer> requestedDays, boolean autoSettle, List<Integer> fallbackDays) {
        if (requestedDays != null && !requestedDays.isEmpty()) {
            boolean hasInvalidDay = requestedDays.stream()
                    .anyMatch(d -> d == null || d < 1 || d > 27);
            if (hasInvalidDay) {
                throw new AppException("Ngày chốt sao kê chỉ hợp lệ từ ngày 1 đến ngày 27", HttpStatus.BAD_REQUEST);
            }
            return requestedDays.stream().distinct().sorted().toList();
        }
        if (!autoSettle) {
            return Collections.emptyList();
        }
        return fallbackDays;
    }

    private GroupResponse buildGroupResponse(Group group, UUID currentUserId) {
        List<GroupMember> groupMembers = groupMemberRepository.findByGroupId(group.getId());
        List<GroupMemberResponse> memberResponses = groupMembers != null
                ? groupMembers.stream().map(m -> GroupMemberResponse.builder()
                        .id(m.getId())
                        .userId(m.getUser().getId())
                        .email(m.getUser().getEmail())
                        .fullName(m.getUser().getFullName())
                        .balance(m.getBalance())
                        .joinedAt(m.getJoinedAt())
                        .build()
                ).collect(Collectors.toList())
                : Collections.emptyList();

        Long myBalance = groupMembers != null
                ? groupMembers.stream()
                        .filter(m -> m.getUser().getId().equals(currentUserId))
                        .map(GroupMember::getBalance)
                        .findFirst()
                        .orElse(0L)
                : 0L;

        return GroupResponse.builder()
                .id(group.getId())
                .name(group.getName())
                .summaryDayOfMonth(group.getSummaryDayOfMonth())
                .autoSettleMonthly(group.isAutoSettleEnabled())
                .disabledEmailTypes(group.getDisabledEmailTypes())
                .createdById(group.getCreatedBy().getId())
                .createdByName(group.getCreatedBy().getFullName())
                .myBalanceInGroup(myBalance)
                .memberCount(groupMemberRepository.countByGroupId(group.getId()))
                .members(memberResponses)
                .createdAt(group.getCreatedAt())
                .build();
    }

    @Transactional
    public GroupMemberResponse addMember(UUID groupId, AddMemberRequest request, CustomUserDetails currentUser) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", HttpStatus.NOT_FOUND));

        // Kiểm tra quyền: Chỉ người tạo nhóm hoặc Admin mới có quyền thêm thành viên
        boolean isCreator = group.getCreatedBy().getId().equals(currentUser.getId());
        boolean isAdmin = currentUser.getUser().getRole() == Role.ADMIN;
        if (!isCreator && !isAdmin) {
            throw new AppException("Chỉ người tạo nhóm hoặc Admin mới có quyền thêm thành viên", HttpStatus.FORBIDDEN);
        }

        String targetEmail = request.getEmail().trim().toLowerCase();
        User targetUser = userRepository.findByEmail(targetEmail)
                .orElseThrow(() -> new AppException("Không tìm thấy người dùng với email: " + targetEmail, HttpStatus.NOT_FOUND));

        if (groupMemberRepository.existsByGroupIdAndUserId(groupId, targetUser.getId())) {
            throw new AppException("Người dùng này đã là thành viên trong nhóm", HttpStatus.CONFLICT);
        }

        GroupMember newMember = GroupMember.builder()
                .group(group)
                .user(targetUser)
                .balance(0L)
                .build();

        GroupMember savedMember = groupMemberRepository.save(newMember);

        return GroupMemberResponse.builder()
                .id(savedMember.getId())
                .userId(targetUser.getId())
                .email(targetUser.getEmail())
                .fullName(targetUser.getFullName())
                .balance(savedMember.getBalance())
                .joinedAt(savedMember.getJoinedAt())
                .build();
    }

    @Transactional(readOnly = true)
    public List<GroupResponse> getMyGroups(CustomUserDetails currentUser) {
        List<GroupMember> myMemberships = groupMemberRepository.findByUserId(currentUser.getId());

        return myMemberships.stream().filter(m -> m.getGroup().getDeletedAt() == null).map(membership -> {
            Group group = membership.getGroup();
            List<GroupMember> groupMembers = groupMemberRepository.findByGroupId(group.getId());
            List<GroupMemberResponse> memberResponses = groupMembers != null
                    ? groupMembers.stream().map(m -> GroupMemberResponse.builder()
                            .id(m.getId())
                            .userId(m.getUser().getId())
                            .email(m.getUser().getEmail())
                            .fullName(m.getUser().getFullName())
                            .balance(m.getBalance())
                            .joinedAt(m.getJoinedAt())
                            .build()
                    ).collect(Collectors.toList())
                    : Collections.emptyList();

            return GroupResponse.builder()
                    .id(group.getId())
                    .name(group.getName())
                    .summaryDayOfMonth(group.getSummaryDayOfMonth())
                    .autoSettleMonthly(group.isAutoSettleEnabled())
                    .disabledEmailTypes(group.getDisabledEmailTypes())
                    .createdById(group.getCreatedBy().getId())
                    .createdByName(group.getCreatedBy().getFullName())
                    .myBalanceInGroup(membership.getBalance())
                    .memberCount(groupMemberRepository.countByGroupId(group.getId()))
                    .members(memberResponses)
                    .createdAt(group.getCreatedAt())
                    .build();
        }).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public GroupDetailResponse getGroupDetail(UUID groupId, CustomUserDetails currentUser) {
        Group group = groupRepository.findById(groupId).filter(g -> g.getDeletedAt() == null)
                .orElseThrow(() -> new AppException("Nhóm không tồn tại", HttpStatus.NOT_FOUND));

        boolean isMember = groupMemberRepository.existsByGroupIdAndUserId(groupId, currentUser.getId());
        boolean isAdmin = currentUser.getUser().getRole() == Role.ADMIN;
        if (!isMember && !isAdmin) {
            throw new AppException("Bạn không có quyền truy cập thông tin nhóm này", HttpStatus.FORBIDDEN);
        }

        List<GroupMember> members = groupMemberRepository.findByGroupId(groupId);
        List<GroupMemberResponse> memberResponses = members.stream().map(m -> GroupMemberResponse.builder()
                .id(m.getId())
                .userId(m.getUser().getId())
                .email(m.getUser().getEmail())
                .fullName(m.getUser().getFullName())
                .balance(m.getBalance())
                .joinedAt(m.getJoinedAt())
                .build()
        ).collect(Collectors.toList());

        User creator = group.getCreatedBy();
        UserResponse creatorResponse = UserResponse.builder()
                .id(creator.getId())
                .email(creator.getEmail())
                .fullName(creator.getFullName())
                .role(creator.getRole())
                .balance(creator.getBalance())
                .build();

        return GroupDetailResponse.builder()
                .id(group.getId())
                .name(group.getName())
                .summaryDayOfMonth(group.getSummaryDayOfMonth())
                .autoSettleMonthly(group.isAutoSettleEnabled())
                .disabledEmailTypes(group.getDisabledEmailTypes())
                .createdBy(creatorResponse)
                .members(memberResponses)
                .createdAt(group.getCreatedAt())
                .build();
    }
}
