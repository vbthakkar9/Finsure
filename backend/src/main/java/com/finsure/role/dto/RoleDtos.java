package com.finsure.role.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class RoleDtos {

    private RoleDtos() {
    }

    public static final String ROLE_CODE = "^$|^[A-Z][A-Z0-9_]{1,49}$";
    public static final String SCOPE_LEVEL = "^(ORGANIZATION|COMPANY|STORE)$";

    public record PermissionDto(String code, String name, String description, String moduleCode, String category,
                                String scopeLevel) {
    }

    public record RoleDto(UUID id, String code, String name, String description, String scopeLevel, boolean system,
                          String status, List<String> permissions, long assignedMembers, long version) {
    }

    public record CreateRoleRequest(
            @Pattern(regexp = ROLE_CODE, message = "must start with a letter and contain A-Z, 0-9 and '_' (max 50)") String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull @Pattern(regexp = SCOPE_LEVEL) String scopeLevel,
            @NotNull @Size(min = 1, message = "select at least one permission") Set<@NotBlank String> permissions) {
    }

    public record UpdateRoleRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull @Size(min = 1, message = "select at least one permission") Set<@NotBlank String> permissions,
            @NotNull Long version) {
    }

    public record CloneRoleRequest(
            @Pattern(regexp = ROLE_CODE, message = "must start with a letter and contain A-Z, 0-9 and '_' (max 50)") String code,
            @NotBlank @Size(max = 100) String name) {
    }
}
