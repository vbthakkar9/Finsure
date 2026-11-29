package com.finsure.organization;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Read-side checks for module enablement of an organization. Always read from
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

}
