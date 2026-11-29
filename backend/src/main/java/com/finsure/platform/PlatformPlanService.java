package com.finsure.platform;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.common.exception.BusinessException;
import com.finsure.platform.dto.PlatformDtos.ModuleOption;
import com.finsure.platform.dto.PlatformDtos.PlanDto;
import com.finsure.platform.dto.PlatformDtos.PlanRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Subscription plans: limits (null = unlimited), price, billing period and included modules.
 * Core modules are always included. A plan that was ever used cannot be deleted, only deactivated;
 * changing a plan affects the limits of every tenant on it immediately.
 */
@Service
@RequiredArgsConstructor
public class PlatformPlanService {

    private final JdbcTemplate jdbc;
    private final PlatformGuard guard;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public List<PlanDto> list() {
        guard.require();
        return jdbc.query(SELECT + " ORDER BY p.is_active DESC, p.price, p.name", (rs, i) -> map(rs));
    }

    @Transactional(readOnly = true)
    public PlanDto get(UUID planId) {
        guard.require();
        return load(planId);
    }

    @Transactional(readOnly = true)
    public List<ModuleOption> modules() {
        guard.require();
        return jdbc.query("SELECT code, name, is_core, is_available FROM module_definitions ORDER BY display_order",
                (rs, i) -> new ModuleOption(rs.getString("code"), rs.getString("name"), rs.getBoolean("is_core"),
                        rs.getBoolean("is_available")));
    }

    @Transactional
    public PlanDto create(PlanRequest r) {
        UUID actor = guard.require();
        String code = StringUtils.hasText(r.code()) ? r.code().trim().toUpperCase(Locale.ROOT) : codeFrom(r.name());
        Boolean exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM subscription_plans WHERE upper(code) = ?)",
                Boolean.class, code);
        if (Boolean.TRUE.equals(exists)) {
            throw BusinessException.conflict("PLAN_CODE_EXISTS", "A plan with code " + code + " already exists");
        }
        UUID id = jdbc.queryForObject("""
                        INSERT INTO subscription_plans (code, name, description, max_organizations, max_companies, max_stores,
                                                        max_users, storage_limit_mb, price, billing_period, is_active,
                                                        created_by, updated_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""", UUID.class,
                code, r.name().trim(), trim(r.description()), r.maxOrganizations(), r.maxCompanies(), r.maxStores(),
                r.maxUsers(), r.storageLimitMb(), r.price(), r.billingPeriod(), r.active(), actor, actor);
        replaceModules(id, r.modules());
        PlanDto after = load(id);
        audit(actor, "PLAN_CREATED", id, null, after);
        return after;
    }

    @Transactional
    public PlanDto update(UUID planId, PlanRequest r) {
        UUID actor = guard.require();
        PlanDto before = load(planId);
        if (r.version() == null || r.version() != before.version()) {
            throw BusinessException.conflict("CONCURRENT_MODIFICATION", "The plan was changed by someone else. Reload and try again.");
        }
        jdbc.update("""
                        UPDATE subscription_plans SET name = ?, description = ?, max_organizations = ?, max_companies = ?,
                               max_stores = ?, max_users = ?, storage_limit_mb = ?, price = ?, billing_period = ?,
                               is_active = ?, updated_at = now(), updated_by = ?, version = version + 1
                        WHERE id = ?""",
                r.name().trim(), trim(r.description()), r.maxOrganizations(), r.maxCompanies(), r.maxStores(),
                r.maxUsers(), r.storageLimitMb(), r.price(), r.billingPeriod(), r.active(), actor, planId);
        replaceModules(planId, r.modules());
        PlanDto after = load(planId);
        audit(actor, "PLAN_UPDATED", planId, before, after);
        return after;
    }

    @Transactional
    public void delete(UUID planId) {
        UUID actor = guard.require();
        PlanDto before = load(planId);
        if (before.tenantsUsing() > 0) {
            throw BusinessException.conflict("PLAN_IN_USE", "This plan has subscriptions. Deactivate it instead.");
        }
        jdbc.update("DELETE FROM subscription_plan_modules WHERE plan_id = ?", planId);
        jdbc.update("DELETE FROM subscription_plans WHERE id = ?", planId);
        audit(actor, "PLAN_DELETED", planId, before, null);
    }

    // ------------------------------------------------------------------ helpers

    private static final String SELECT = """
            SELECT p.id, p.code, p.name, p.description, p.max_organizations, p.max_companies, p.max_stores, p.max_users,
                   p.storage_limit_mb, p.price, p.currency_code, p.billing_period, p.is_active, p.version,
                   (SELECT count(DISTINCT ts.tenant_id) FROM tenant_subscriptions ts WHERE ts.plan_id = p.id) AS tenants_using,
                   ARRAY(SELECT spm.module_code FROM subscription_plan_modules spm WHERE spm.plan_id = p.id
                         ORDER BY spm.module_code) AS modules
            FROM subscription_plans p""";

    private PlanDto load(UUID planId) {
        return jdbc.query(SELECT + " WHERE p.id = ?", (rs, i) -> map(rs), planId).stream().findFirst()
                .orElseThrow(() -> BusinessException.notFound("Plan"));
    }

    private void replaceModules(UUID planId, List<String> requested) {
        List<String> known = jdbc.queryForList("SELECT code FROM module_definitions", String.class);
        List<String> core = jdbc.queryForList("SELECT code FROM module_definitions WHERE is_core", String.class);
        Set<String> modules = new LinkedHashSet<>(core);
        for (String m : requested) {
            String code = m.trim().toUpperCase(Locale.ROOT);
            if (!known.contains(code)) {
                throw BusinessException.badRequest("UNKNOWN_MODULE", "Unknown module " + code);
            }
            modules.add(code);
        }
        jdbc.update("DELETE FROM subscription_plan_modules WHERE plan_id = ?", planId);
        for (String m : modules) {
            jdbc.update("INSERT INTO subscription_plan_modules (plan_id, module_code) VALUES (?, ?)", planId, m);
        }
    }

    private PlanDto map(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.sql.Array arr = rs.getArray("modules");
        List<String> modules = new ArrayList<>();
        if (arr != null) {
            for (Object o : (Object[]) arr.getArray()) {
                modules.add(o.toString());
            }
        }
        return new PlanDto(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                rs.getString("description"), (Integer) rs.getObject("max_organizations"),
                (Integer) rs.getObject("max_companies"), (Integer) rs.getObject("max_stores"),
                (Integer) rs.getObject("max_users"), (Integer) rs.getObject("storage_limit_mb"), rs.getBigDecimal("price"),
                rs.getString("currency_code"), rs.getString("billing_period"), rs.getBoolean("is_active"), modules,
                rs.getLong("tenants_using"), rs.getLong("version"));
    }

    private static String codeFrom(String name) {
        String code = name.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("(^_|_$)", "");
        if (code.isEmpty() || !Character.isLetter(code.charAt(0))) {
            code = "PLAN_" + code;
        }
        return code.length() > 50 ? code.substring(0, 50) : code;
    }

    private void audit(UUID actor, String action, UUID planId, Object before, Object after) {
        auditService.record(AuditEvent.builder().actorUserId(actor).category(AuditCategory.SECURITY).action(action)
                .entityType("subscription_plan").entityId(planId).before(before).after(after)
                .details(Map.of("planId", planId)).build());
    }

    private static String trim(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
