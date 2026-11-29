package com.finsure.member.dto;

import com.finsure.authorization.ScopeType;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class MemberDtos {

    private MemberDtos() {
    }

    public record RoleBadge(String scopeType, String scopeName, String roleName) {
    }

    public record MemberDto(UUID userId, String email, String fullName, String mobile, String status, boolean owner,
                            Instant joinedAt, Instant lastLoginAt, List<RoleBadge> roles) {
    }

    public record AssignmentDto(UUID id, String scopeType, UUID scopeId, UUID companyId, UUID storeId, String scopeName,
                                UUID roleId, String roleCode, String roleName, boolean roleSystem, String roleStatus) {
    }

    public record MemberDetailDto(MemberDto member, List<AssignmentDto> assignments, boolean manageable) {
    }

    public record AssignRoleRequest(@NotNull UUID roleId, @NotNull ScopeType scopeType, UUID scopeId) {
    }
}
