package com.finsure.role;

import com.finsure.common.api.ApiResponse;
import com.finsure.role.dto.RoleDtos.CloneRoleRequest;
import com.finsure.role.dto.RoleDtos.CreateRoleRequest;
import com.finsure.role.dto.RoleDtos.PermissionDto;
import com.finsure.role.dto.RoleDtos.RoleDto;
import com.finsure.role.dto.RoleDtos.UpdateRoleRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Roles and the permission catalogue of the selected organization. Authorization (ROLE_VIEW /
 * ROLE_MANAGE in the validated organization context, plus the escalation rules) is enforced in
 * {@link RoleService} through CommonAuthorizationService and RoleGrantPolicy.
 */
@Tag(name = "Roles and permissions")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class RoleController {

    private final RoleService roleService;

    @Operation(summary = "Permission catalogue (modules enabled for the organization), with grantable scope level")
    @GetMapping("/permissions")
    public ApiResponse<List<PermissionDto>> permissions() {
        return ApiResponse.ok(roleService.permissionCatalogue());
    }

    @Operation(summary = "System roles and the organization's custom roles (ROLE_VIEW)")
    @GetMapping("/roles")
    public ApiResponse<List<RoleDto>> list() {
        return ApiResponse.ok(roleService.list());
    }

    @GetMapping("/roles/{roleId}")
    public ApiResponse<RoleDto> get(@PathVariable UUID roleId) {
        return ApiResponse.ok(roleService.get(roleId));
    }

    @Operation(summary = "Create a custom role (ROLE_MANAGE; only permissions you hold)")
    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RoleDto> create(@Valid @RequestBody CreateRoleRequest request) {
        return ApiResponse.ok(roleService.create(request));
    }

    @Operation(summary = "Copy a system or custom role into a new editable custom role")
    @PostMapping("/roles/{roleId}/clone")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RoleDto> cloneRole(@PathVariable UUID roleId, @Valid @RequestBody CloneRoleRequest request) {
        return ApiResponse.ok(roleService.cloneRole(roleId, request));
    }

    @Operation(summary = "Edit a custom role. Takes effect for its holders on their next request.")
    @PutMapping("/roles/{roleId}")
    public ApiResponse<RoleDto> update(@PathVariable UUID roleId, @Valid @RequestBody UpdateRoleRequest request) {
        return ApiResponse.ok(roleService.update(roleId, request));
    }

    @PostMapping("/roles/{roleId}/deactivate")
    public ApiResponse<RoleDto> deactivate(@PathVariable UUID roleId) {
        return ApiResponse.ok(roleService.setStatus(roleId, false));
    }

    @PostMapping("/roles/{roleId}/activate")
    public ApiResponse<RoleDto> activate(@PathVariable UUID roleId) {
        return ApiResponse.ok(roleService.setStatus(roleId, true));
    }

    @Operation(summary = "Delete a custom role that was never assigned or invited")
    @DeleteMapping("/roles/{roleId}")
    public ApiResponse<Void> delete(@PathVariable UUID roleId) {
        roleService.delete(roleId);
        return ApiResponse.ok();
    }
}
