package com.finsure.organization;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.organization.dto.OrganizationDtos.FeatureDto;
import com.finsure.organization.dto.OrganizationDtos.ModuleDto;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Module enablement and feature flags of an organization (spec §10 SaaS, §12 configuration-driven
 * module activation). Modules can only be enabled when they are available and included in the
 * tenant's subscription plan. Disabling keeps all data. Permissions and settings of a disabled
 * module stop applying on the next request because authorization reads enablement from the database.
 */
@Service
@RequiredArgsConstructor
public class ModuleService {

    private final JdbcTemplate jdbc;
    private final ModuleAccess moduleAccess;
    private final SubscriptionService subscriptionService;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public List<ModuleDto> modules(UUID orgId) {
        UUID tenantId = tenantOf(orgId);
        Set<String> inPlan = new HashSet<>(subscriptionService.tenantPlanModules(tenantId));
        return jdbc.query("""
                        SELECT md.code, md.name, md.description, md.is_available, md.is_core,
                               COALESCE(om.enabled, FALSE) OR md.is_core AS enabled
                        FROM module_definitions md
                        LEFT JOIN organization_modules om ON om.module_code = md.code AND om.organization_id = ?
                        ORDER BY md.display_order""",
                (rs, i) -> new ModuleDto(rs.getString("code"), rs.getString("name"), rs.getString("description"),
                        rs.getBoolean("enabled"), rs.getBoolean("is_available"), rs.getBoolean("is_core"),
                        rs.getBoolean("is_core") || inPlan.contains(rs.getString("code"))), orgId);
    }

    @Transactional(readOnly = true)
    public List<FeatureDto> features(UUID orgId) {
        Set<String> enabledModules = moduleAccess.enabledModules(orgId);
        return jdbc.query("""
                        SELECT fd.code, fd.module_code, fd.name, fd.description, fd.default_enabled, ofe.enabled AS override
                        FROM feature_definitions fd
                        JOIN module_definitions md ON md.code = fd.module_code
                        LEFT JOIN organization_features ofe ON ofe.feature_code = fd.code AND ofe.organization_id = ?
                        ORDER BY md.display_order, fd.name""",
                (rs, i) -> {
                    Boolean override = (Boolean) rs.getObject("override");
                    boolean moduleEnabled = enabledModules.contains(rs.getString("module_code"));
                    boolean value = override != null ? override : rs.getBoolean("default_enabled");
                    return new FeatureDto(rs.getString("code"), rs.getString("module_code"), rs.getString("name"),
                            rs.getString("description"), value && moduleEnabled, rs.getBoolean("default_enabled"),
                            override != null, moduleEnabled);
                }, orgId);
    }

    /** Enables or disables a module. Requires MODULE_MANAGE in the organization. */
    @Transactional
    public ModuleDto setModule(UUID orgId, String code, boolean enabled) {
        AuthorizedContext ctx = requireManage(orgId);
        List<Map<String, Object>> defs = jdbc.queryForList(
                "SELECT is_available, is_core FROM module_definitions WHERE code = ?", code);
        if (defs.isEmpty()) {
            throw BusinessException.notFound("Module");
        }
        if (Boolean.TRUE.equals(defs.get(0).get("is_core"))) {
            throw BusinessException.badRequest("MODULE_CORE", "This module is part of the platform and is always on");
        }
        if (enabled && !Boolean.TRUE.equals(defs.get(0).get("is_available"))) {
            throw BusinessException.badRequest("MODULE_NOT_AVAILABLE", "This module is not available yet");
        }
        if (enabled && !subscriptionService.tenantPlanModules(ctx.tenantId()).contains(code)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "MODULE_NOT_IN_PLAN",
                    "Your subscription plan does not include this module");
        }
        boolean before = moduleAccess.isModuleEnabled(orgId, code);
        if (before != enabled) {
            UUID actor = SecurityUtils.currentUserId();
            jdbc.update("""
                            INSERT INTO organization_modules (tenant_id, organization_id, module_code, enabled, enabled_at,
                                                              disabled_at, created_by, updated_by)
                            VALUES (?, ?, ?, ?, CASE WHEN ? THEN now() END, CASE WHEN ? THEN NULL ELSE now() END, ?, ?)
                            ON CONFLICT (organization_id, module_code) DO UPDATE
                            SET enabled = EXCLUDED.enabled,
                                enabled_at = CASE WHEN EXCLUDED.enabled THEN now() ELSE organization_modules.enabled_at END,
                                disabled_at = CASE WHEN EXCLUDED.enabled THEN organization_modules.disabled_at ELSE now() END,
                                updated_at = now(), updated_by = EXCLUDED.updated_by,
                                version = organization_modules.version + 1""",
                    ctx.tenantId(), orgId, code, enabled, enabled, enabled, actor, actor);
            audit(ctx, enabled ? "MODULE_ENABLED" : "MODULE_DISABLED", "organization_module",
                    Map.of("module", code), before, enabled);
        }
        return modules(orgId).stream().filter(m -> m.code().equals(code)).findFirst().orElseThrow();
    }

    /** Sets a feature switch. A feature can only be turned on while its module is enabled. */
    @Transactional
    public FeatureDto setFeature(UUID orgId, String code, boolean enabled) {
        AuthorizedContext ctx = requireManage(orgId);
        List<String> modules = jdbc.queryForList("SELECT module_code FROM feature_definitions WHERE code = ?",
                String.class, code);
        if (modules.isEmpty()) {
            throw BusinessException.notFound("Feature");
        }
        if (enabled && !moduleAccess.isModuleEnabled(orgId, modules.get(0))) {
            throw BusinessException.badRequest("MODULE_DISABLED", "Enable the module of this feature first");
        }
        boolean before = moduleAccess.isFeatureEnabled(orgId, code);
        UUID actor = SecurityUtils.currentUserId();
        jdbc.update("""
                        INSERT INTO organization_features (tenant_id, organization_id, feature_code, enabled, created_by, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?)
                        ON CONFLICT (organization_id, feature_code) DO UPDATE
                        SET enabled = EXCLUDED.enabled, updated_at = now(), updated_by = EXCLUDED.updated_by,
                            version = organization_features.version + 1""",
                ctx.tenantId(), orgId, code, enabled, actor, actor);
        if (before != enabled) {
            audit(ctx, enabled ? "FEATURE_ENABLED" : "FEATURE_DISABLED", "organization_feature",
                    Map.of("feature", code), before, enabled);
        }
        return features(orgId).stream().filter(f -> f.code().equals(code)).findFirst().orElseThrow();
    }

    private AuthorizedContext requireManage(UUID orgId) {
        AuthorizedContext ctx = contextResolver.forOrganization(SecurityUtils.currentUserId(), orgId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, orgId));
        authorizationService.require(ctx, "MODULE_MANAGE");
        return ctx;
    }

    private UUID tenantOf(UUID orgId) {
        return jdbc.queryForObject("SELECT tenant_id FROM organizations WHERE id = ?", UUID.class, orgId);
    }

    private void audit(AuthorizedContext ctx, String action, String entityType, Map<String, Object> details,
                       boolean before, boolean after) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .category(AuditCategory.CONFIGURATION).action(action).entityType(entityType)
                .before(Map.of("enabled", before)).after(Map.of("enabled", after)).details(details).build());
    }
}
