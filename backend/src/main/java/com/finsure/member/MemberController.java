package com.finsure.member;

import com.finsure.authorization.ScopeType;
import com.finsure.common.api.ApiResponse;
import com.finsure.common.api.PageResponse;
import com.finsure.member.dto.MemberDtos.AssignRoleRequest;
import com.finsure.member.dto.MemberDtos.AssignmentDto;
import com.finsure.member.dto.MemberDtos.MemberDetailDto;
import com.finsure.member.dto.MemberDtos.MemberDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Members of the selected organization. USER_VIEW / USER_MANAGE are checked in the validated
 * organization context by {@link MemberService}; member-protection and escalation rules by
 * RoleGrantPolicy.
 */
@Tag(name = "Users")
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class MemberController {

    private final MemberService memberService;

    @Operation(summary = "Members of the organization (USER_VIEW)")
    @GetMapping
    public ApiResponse<PageResponse<MemberDto>> list(@RequestParam(required = false) String status,
                                                     @RequestParam(required = false) String q,
                                                     @RequestParam(required = false) UUID roleId,
                                                     @RequestParam(required = false) UUID storeId,
                                                     @RequestParam(defaultValue = "0") int page,
                                                     @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(memberService.list(status, q, roleId, storeId, page, size));
    }

    @GetMapping("/{userId}")
    public ApiResponse<MemberDetailDto> get(@PathVariable UUID userId) {
        return ApiResponse.ok(memberService.get(userId));
    }

    @Operation(summary = "Role assignments of a member, grouped by scope")
    @GetMapping("/{userId}/roles")
    public ApiResponse<List<AssignmentDto>> roles(@PathVariable UUID userId) {
        return ApiResponse.ok(memberService.get(userId).assignments());
    }

    @Operation(summary = "Assign a role at organization, company or store scope (USER_MANAGE)")
    @PostMapping("/{userId}/roles")
    public ApiResponse<MemberDetailDto> assignRole(@PathVariable UUID userId, @Valid @RequestBody AssignRoleRequest request) {
        return ApiResponse.ok(memberService.assignRole(userId, request));
    }

    @Operation(summary = "Revoke one role assignment")
    @DeleteMapping("/{userId}/roles/{scopeType}/{assignmentId}")
    public ApiResponse<MemberDetailDto> revokeRole(@PathVariable UUID userId, @PathVariable ScopeType scopeType,
                                                   @PathVariable UUID assignmentId) {
        return ApiResponse.ok(memberService.revokeRole(userId, scopeType, assignmentId));
    }

    @Operation(summary = "Suspend a member. Access ends on their next request.")
    @PostMapping("/{userId}/suspend")
    public ApiResponse<MemberDetailDto> suspend(@PathVariable UUID userId) {
        return ApiResponse.ok(memberService.suspend(userId));
    }

    @PostMapping("/{userId}/reactivate")
    public ApiResponse<MemberDetailDto> reactivate(@PathVariable UUID userId) {
        return ApiResponse.ok(memberService.reactivate(userId));
    }

    @Operation(summary = "Remove a member from the organization (deletes their roles here)")
    @DeleteMapping("/{userId}")
    public ApiResponse<Void> remove(@PathVariable UUID userId) {
        memberService.remove(userId);
        return ApiResponse.ok();
    }
}
