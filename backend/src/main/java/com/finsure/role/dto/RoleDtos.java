package com.finsure.role.dto;

import java.util.List;
import java.util.UUID;

public final class RoleDtos {

    private RoleDtos() {
    }

    public record PermissionDto(String code, String name, String description, String category) {
    }

    /** A built-in role with the permissions it grants. */
    public record RoleDto(UUID id, String code, String name, String description, String scopeLevel,
                          List<PermissionDto> permissions) {
    }
}
