package com.finsure.organization;

import com.finsure.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Read-side checks for module enablement and feature flags of an organization. Always read from
 * the database (no cache), so switching a module or feature applies to the next request.
 */
@Component
@RequiredArgsConstructor
public class ModuleAccess {

    private final JdbcTemplate jdbc;

    /** Codes of modules enabled for the organization (core modules always included). */
    public Set<String> enabledModules(UUID orgId) {
        return new HashSet<>(jdbc.queryForList("""
                        SELECT md.code FROM module_definitions md
                        WHERE md.is_core OR EXISTS (SELECT 1 FROM organization_modules om
                            WHERE om.organization_id = ? AND om.module_code = md.code AND om.enabled)""",
                String.class, orgId));
    }

    public boolean isModuleEnabled(UUID orgId, String moduleCode) {
        Boolean enabled = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM module_definitions md WHERE md.code = ? AND (md.is_core OR EXISTS (
                            SELECT 1 FROM organization_modules om
                            WHERE om.organization_id = ? AND om.module_code = md.code AND om.enabled)))""",
                Boolean.class, moduleCode, orgId);
        return Boolean.TRUE.equals(enabled);
    }

    /** A feature is on when its module is enabled and the organization override (or the default) is on. */
    public boolean isFeatureEnabled(UUID orgId, String featureCode) {
        Boolean enabled = jdbc.queryForObject("""
                        SELECT COALESCE(ofe.enabled, fd.default_enabled)
                               AND (md.is_core OR EXISTS (SELECT 1 FROM organization_modules om
                                    WHERE om.organization_id = ? AND om.module_code = md.code AND om.enabled))
                        FROM feature_definitions fd
                        JOIN module_definitions md ON md.code = fd.module_code
                        LEFT JOIN organization_features ofe ON ofe.feature_code = fd.code AND ofe.organization_id = ?
                        WHERE fd.code = ?""",
                Boolean.class, orgId, orgId, featureCode);
        return Boolean.TRUE.equals(enabled);
    }

    /** Throws 400 FEATURE_DISABLED when the feature is off for the organization. */
    public void requireFeature(UUID orgId, String featureCode, String message) {
        if (!isFeatureEnabled(orgId, featureCode)) {
            throw BusinessException.badRequest("FEATURE_DISABLED", message);
        }
    }
}
