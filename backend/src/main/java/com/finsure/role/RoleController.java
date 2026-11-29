package com.finsure.role;

import com.finsure.common.api.ApiResponse;
import com.finsure.role.dto.RoleDtos.PermissionDto;
import com.finsure.role.dto.RoleDtos.RoleDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The built-in roles (read-only), used by the invite and role-assignment dialogs. */
@Tag(name = "Roles")
@RestController
@RequestMapping("/api/v1/roles")
@RequiredArgsConstructor
public class RoleController {

    private final RoleRepository roleRepository;
    private final JdbcTemplate jdbc;

    @Operation(summary = "Built-in roles and the permissions they grant")
    @GetMapping
    @PreAuthorize("@commonAuthorizationService.hasPermission(authentication, 'USER_VIEW')")
    public ApiResponse<List<RoleDto>> list() {
        return ApiResponse.ok(roleRepository.findByStatusOrderBySortOrder("ACTIVE").stream()
                .map(r -> new RoleDto(r.getId(), r.getCode(), r.getName(), r.getDescription(), r.getScopeLevel(),
                        jdbc.query("""
                                        SELECT p.code, p.name, p.description, p.category FROM role_permissions rp
                                        JOIN permissions p ON p.id = rp.permission_id WHERE rp.role_id = ?
                                        ORDER BY p.category, p.code""",
                                (rs, i) -> new PermissionDto(rs.getString("code"), rs.getString("name"),
                                        rs.getString("description"), rs.getString("category")), r.getId())))
                .toList());
    }
}
