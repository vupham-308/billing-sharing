package com.kai.billingsharing.controller;

import com.kai.billingsharing.dto.request.AddMemberRequest;
import com.kai.billingsharing.dto.request.CreateGroupRequest;
import com.kai.billingsharing.dto.request.UpdateGroupSettlementRequest;
import com.kai.billingsharing.dto.response.GroupDetailResponse;
import com.kai.billingsharing.dto.response.GroupMemberResponse;
import com.kai.billingsharing.dto.response.GroupResponse;
import com.kai.billingsharing.dto.response.ManualSettlementResponse;
import com.kai.billingsharing.security.CustomUserDetails;
import com.kai.billingsharing.service.GroupService;
import com.kai.billingsharing.service.ScheduledTaskService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/groups")
@RequiredArgsConstructor
public class GroupController {

    private final GroupService groupService;
    private final ScheduledTaskService scheduledTaskService;

    @PostMapping
    public ResponseEntity<GroupResponse> createGroup(
            @Valid @RequestBody CreateGroupRequest request,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        GroupResponse response = groupService.createGroup(request, currentUser);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @DeleteMapping("/{groupId}")
    public ResponseEntity<Void> deleteGroup(@PathVariable UUID groupId, @AuthenticationPrincipal CustomUserDetails user) {
        groupService.deleteGroup(groupId, user);
        return ResponseEntity.noContent().build();
    }

    public record RenameGroupRequest(@jakarta.validation.constraints.NotBlank
                                     @jakarta.validation.constraints.Size(max = 255) String name) {}

    @PatchMapping("/{groupId}/name")
    public GroupResponse renameGroup(@PathVariable UUID groupId, @Valid @RequestBody RenameGroupRequest request,
                                     @AuthenticationPrincipal CustomUserDetails user) {
        return groupService.renameGroup(groupId, request.name(), user);
    }

    @DeleteMapping("/{groupId}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable UUID groupId, @PathVariable UUID userId,
                             @AuthenticationPrincipal CustomUserDetails user) {
        groupService.removeMember(groupId, userId, user);
    }

    @PostMapping("/{groupId}/members")
    public ResponseEntity<GroupMemberResponse> addMember(
            @PathVariable UUID groupId,
            @Valid @RequestBody AddMemberRequest request,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        GroupMemberResponse response = groupService.addMember(groupId, request, currentUser);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<GroupResponse>> getMyGroups(
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        List<GroupResponse> response = groupService.getMyGroups(currentUser);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{groupId}")
    public ResponseEntity<GroupDetailResponse> getGroupDetail(
            @PathVariable UUID groupId,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        GroupDetailResponse response = groupService.getGroupDetail(groupId, currentUser);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{groupId}/members")
    public ResponseEntity<List<GroupMemberResponse>> getGroupMembers(
            @PathVariable UUID groupId,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        GroupDetailResponse response = groupService.getGroupDetail(groupId, currentUser);
        return ResponseEntity.ok(response.getMembers());
    }

    public record EmailSettingsRequest(@jakarta.validation.constraints.NotNull java.util.Set<com.kai.billingsharing.entity.enums.EmailType> disabledEmailTypes) {}

    @PutMapping("/{groupId}/email-settings")
    public ResponseEntity<GroupResponse> updateEmailSettings(@PathVariable UUID groupId,
            @Valid @RequestBody EmailSettingsRequest request,
            @AuthenticationPrincipal CustomUserDetails user) {
        return ResponseEntity.ok(groupService.updateEmailSettings(groupId, request.disabledEmailTypes(), user));
    }

    @PostMapping("/{groupId}/settle-early")
    public ResponseEntity<ManualSettlementResponse> settleEarly(
            @PathVariable UUID groupId,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        return ResponseEntity.ok(scheduledTaskService.settleGroupEarly(groupId, currentUser));
    }

    @PutMapping("/{groupId}/settlement-settings")
    public ResponseEntity<GroupResponse> updateSettlementSettings(
            @PathVariable UUID groupId,
            @Valid @RequestBody UpdateGroupSettlementRequest request,
            @AuthenticationPrincipal CustomUserDetails currentUser
    ) {
        return ResponseEntity.ok(groupService.updateSettlementSettings(groupId, request, currentUser));
    }
}
