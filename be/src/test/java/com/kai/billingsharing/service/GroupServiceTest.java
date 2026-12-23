package com.kai.billingsharing.service;

import com.kai.billingsharing.dto.request.AddMemberRequest;
import com.kai.billingsharing.dto.request.CreateGroupRequest;
import com.kai.billingsharing.dto.request.UpdateGroupSettlementRequest;
import com.kai.billingsharing.dto.response.GroupDetailResponse;
import com.kai.billingsharing.dto.response.GroupMemberResponse;
import com.kai.billingsharing.dto.response.GroupResponse;
import com.kai.billingsharing.entity.Group;
import com.kai.billingsharing.entity.GroupMember;
import com.kai.billingsharing.entity.User;
import com.kai.billingsharing.entity.enums.Role;
import com.kai.billingsharing.exception.AppException;
import com.kai.billingsharing.repository.GroupMemberRepository;
import com.kai.billingsharing.repository.GroupRepository;
import com.kai.billingsharing.repository.UserRepository;
import com.kai.billingsharing.security.CustomUserDetails;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupServiceTest {

    @Mock
    private GroupRepository groupRepository;

    @Mock
    private GroupMemberRepository groupMemberRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private GroupService groupService;

    private User adminUser;
    private User normalUser;
    private CustomUserDetails adminUserDetails;

    @BeforeEach
    void setUp() {
        adminUser = User.builder()
                .id(UUID.randomUUID())
                .email("admin@example.com")
                .fullName("Admin User")
                .role(Role.ADMIN)
                .balance(0L)
                .build();
        adminUserDetails = new CustomUserDetails(adminUser);

        normalUser = User.builder()
                .id(UUID.randomUUID())
                .email("member@example.com")
                .fullName("Normal Member")
                .role(Role.USER)
                .balance(0L)
                .build();
    }

    @Test
    void testCreateGroup_Success() {
        CreateGroupRequest request = CreateGroupRequest.builder()
                .name("Nhóm Du Lịch")
                .summaryDayOfMonth(List.of(25))
                .build();

        Group savedGroup = Group.builder()
                .id(UUID.randomUUID())
                .name("Nhóm Du Lịch")
                .summaryDayOfMonth(List.of(25))
                .createdBy(adminUser)
                .build();

        when(groupRepository.save(any(Group.class))).thenReturn(savedGroup);
        when(groupMemberRepository.save(any(GroupMember.class))).thenAnswer(i -> i.getArgument(0));

        GroupResponse response = groupService.createGroup(request, adminUserDetails);

        assertNotNull(response);
        assertEquals("Nhóm Du Lịch", response.getName());
        assertEquals(List.of(25), response.getSummaryDayOfMonth());
        assertEquals(adminUser.getId(), response.getCreatedById());
        assertEquals(0L, response.getMyBalanceInGroup());

        verify(groupRepository, times(1)).save(any(Group.class));
        verify(groupMemberRepository, times(1)).save(any(GroupMember.class));
    }

    @Test
    void testCreateGroup_InvalidSummaryDay_ThrowsBadRequest() {
        CreateGroupRequest request = CreateGroupRequest.builder()
                .name("Nhóm Không Hợp Lệ")
                .summaryDayOfMonth(List.of(15, 30))
                .build();

        AppException ex = assertThrows(AppException.class, () ->
                groupService.createGroup(request, adminUserDetails)
        );

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().contains("1 đến ngày 27"));
        verify(groupRepository, never()).save(any());
    }

    @Test
    void testAddMember_Success() {
        UUID groupId = UUID.randomUUID();
        Group group = Group.builder()
                .id(groupId)
                .name("Nhóm Bạn Thân")
                .createdBy(adminUser)
                .build();

        AddMemberRequest request = AddMemberRequest.builder()
                .email("member@example.com")
                .build();

        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(userRepository.findByEmail("member@example.com")).thenReturn(Optional.of(normalUser));
        when(groupMemberRepository.existsByGroupIdAndUserId(groupId, normalUser.getId())).thenReturn(false);
        when(groupMemberRepository.save(any(GroupMember.class))).thenAnswer(i -> {
            GroupMember gm = i.getArgument(0);
            gm.setId(UUID.randomUUID());
            return gm;
        });

        GroupMemberResponse response = groupService.addMember(groupId, request, adminUserDetails);

        assertNotNull(response);
        assertEquals(normalUser.getId(), response.getUserId());
        assertEquals("member@example.com", response.getEmail());
        assertEquals(0L, response.getBalance());
        verify(groupMemberRepository, times(1)).save(any(GroupMember.class));
    }

    @Test
    void testGetMyGroups_ReturnsActualMemberCount() {
        UUID groupId = UUID.randomUUID();
        Group group = Group.builder().id(groupId).name("Group").createdBy(adminUser).build();
        GroupMember membership = GroupMember.builder().group(group).user(adminUser).balance(0L).build();
        when(groupMemberRepository.findByUserId(adminUser.getId())).thenReturn(List.of(membership));
        when(groupMemberRepository.countByGroupId(groupId)).thenReturn(3L);

        var result = groupService.getMyGroups(adminUserDetails);

        assertEquals(3L, result.get(0).getMemberCount());
        assertEquals(groupId, result.get(0).getId());
    }

    @Test
    void testAddMember_DuplicateMember_ThrowsConflict() {
        UUID groupId = UUID.randomUUID();
        Group group = Group.builder()
                .id(groupId)
                .name("Nhóm Bạn Thân")
                .createdBy(adminUser)
                .build();

        AddMemberRequest request = AddMemberRequest.builder()
                .email("member@example.com")
                .build();

        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(userRepository.findByEmail("member@example.com")).thenReturn(Optional.of(normalUser));
        when(groupMemberRepository.existsByGroupIdAndUserId(groupId, normalUser.getId())).thenReturn(true);

        AppException ex = assertThrows(AppException.class, () -> groupService.addMember(groupId, request, adminUserDetails));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertTrue(ex.getMessage().contains("đã là thành viên"));
    }

    @Test
    void testCreateGroup_ManualSettlementOnly_AllowsEmptyDays() {
        CreateGroupRequest request = CreateGroupRequest.builder()
                .name("Nhóm Tất Toán Thủ Công")
                .autoSettleMonthly(false)
                .build();

        Group savedGroup = Group.builder()
                .id(UUID.randomUUID())
                .name("Nhóm Tất Toán Thủ Công")
                .summaryDayOfMonth(List.of())
                .autoSettleMonthly(false)
                .createdBy(adminUser)
                .build();

        when(groupRepository.save(any(Group.class))).thenReturn(savedGroup);
        when(groupMemberRepository.save(any(GroupMember.class))).thenAnswer(i -> i.getArgument(0));

        GroupResponse response = groupService.createGroup(request, adminUserDetails);

        assertFalse(response.isAutoSettleMonthly());
        assertTrue(response.getSummaryDayOfMonth().isEmpty());
    }

    @Test
    void testUpdateSettlementSettings_LeaderCanToggleAndEditDays() {
        UUID groupId = UUID.randomUUID();
        Group group = Group.builder()
                .id(groupId)
                .name("Nhóm Test")
                .summaryDayOfMonth(new java.util.ArrayList<>(List.of(25)))
                .autoSettleMonthly(true)
                .createdBy(adminUser)
                .build();

        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(groupRepository.save(any(Group.class))).thenAnswer(i -> i.getArgument(0));
        when(groupMemberRepository.findByGroupId(groupId)).thenReturn(List.of());
        when(groupMemberRepository.countByGroupId(groupId)).thenReturn(1L);

        // Switch to manual only
        GroupResponse manualRes = groupService.updateSettlementSettings(
                groupId,
                UpdateGroupSettlementRequest.builder().autoSettleMonthly(false).build(),
                adminUserDetails
        );
        assertFalse(manualRes.isAutoSettleMonthly());
        assertEquals(List.of(25), manualRes.getSummaryDayOfMonth());

        // Switch back to auto with new days
        GroupResponse autoRes = groupService.updateSettlementSettings(
                groupId,
                UpdateGroupSettlementRequest.builder().autoSettleMonthly(true).summaryDayOfMonth(List.of(15, 5)).build(),
                adminUserDetails
        );
        assertTrue(autoRes.isAutoSettleMonthly());
        assertEquals(List.of(5, 15), autoRes.getSummaryDayOfMonth());
    }

    @Test
    void testUpdateSettlementSettings_NonLeaderThrowsForbidden() {
        UUID groupId = UUID.randomUUID();
        Group group = Group.builder()
                .id(groupId)
                .name("Nhóm Test")
                .createdBy(adminUser)
                .build();

        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));

        AppException ex = assertThrows(AppException.class, () -> groupService.updateSettlementSettings(
                groupId,
                UpdateGroupSettlementRequest.builder().autoSettleMonthly(false).build(),
                new CustomUserDetails(normalUser)
        ));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        verify(groupRepository, never()).save(any());
    }

    @Mock
    private com.kai.billingsharing.repository.PaymentRequestRepository paymentRequests;
    @Mock
    private com.kai.billingsharing.repository.TransactionSharingMemberRepository transactionShares;

    @Test
    void leaderCanRemoveSettledMemberButCannotRemoveMemberWithDebt() {
        UUID groupId = UUID.randomUUID();
        Group group = Group.builder().id(groupId).createdBy(adminUser).build();
        GroupMember member = GroupMember.builder().group(group).user(normalUser).balance(-500L).build();
        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        when(groupMemberRepository.findByGroupIdAndUserId(groupId, normalUser.getId())).thenReturn(Optional.of(member));
        when(paymentRequests.findActiveRequestsByGroupId(eq(groupId), anyList())).thenReturn(List.of());
        when(transactionShares.findByTransactionGroupIdAndIsPaidFalse(groupId)).thenReturn(List.of());

        assertEquals(HttpStatus.CONFLICT, assertThrows(AppException.class,
                () -> groupService.removeMember(groupId, normalUser.getId(), adminUserDetails)).getStatus());
        verify(groupMemberRepository, never()).delete(any());

        member.setBalance(0L);
        groupService.removeMember(groupId, normalUser.getId(), adminUserDetails);
        verify(groupMemberRepository).delete(member);
    }

    @Test
    void memberCannotRenameGroupOrRemoveItsLeader() {
        UUID groupId = UUID.randomUUID();
        Group group = Group.builder().id(groupId).name("Nhóm mẫu").createdBy(adminUser).build();
        when(groupRepository.findById(groupId)).thenReturn(Optional.of(group));
        var member = new CustomUserDetails(normalUser);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(AppException.class,
                () -> groupService.renameGroup(groupId, "Tên mới", member)).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(AppException.class,
                () -> groupService.removeMember(groupId, adminUser.getId(), adminUserDetails)).getStatus());
        assertEquals("Nhóm mẫu", group.getName());
    }
}
