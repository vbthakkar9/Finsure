package com.finsure.subscription;

import com.finsure.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Tenant subscriptions, plan limits and module entitlements. Limits come from the plan
 * (with optional per-tenant overrides) and are enforced when entities are created.
 */
@Service
@RequiredArgsConstructor
public class SubscriptionService {

    private final JdbcTemplate jdbc;

    /** Starts the default trial plan for a new tenant and returns the plan id. */
    @Transactional
    public UUID startDefaultTrial(UUID tenantId) {
        List<TrialPlan> plans = jdbc.query("""
                        SELECT id, trial_days FROM subscription_plans WHERE is_default_trial AND is_active""",
                (rs, i) -> new TrialPlan(rs.getObject("id", UUID.class), (Integer) rs.getObject("trial_days")));
        if (plans.isEmpty()) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "NO_TRIAL_PLAN",
                    "Registration is temporarily unavailable (no trial plan configured)");
        }
        TrialPlan plan = plans.get(0);
        Instant start = Instant.now();
        Instant end = plan.trialDays() == null ? null : start.plus(Duration.ofDays(plan.trialDays()));
        jdbc.update("""
                        INSERT INTO tenant_subscriptions (tenant_id, plan_id, status, starts_at, ends_at)
                        VALUES (?, ?, 'TRIAL', ?, ?)""",
                tenantId, plan.id(), Timestamp.from(start), end == null ? null : Timestamp.from(end));
        return plan.id();
    }

    public List<String> planModules(UUID planId) {
        return jdbc.queryForList("SELECT module_code FROM subscription_plan_modules WHERE plan_id = ? ORDER BY module_code",
                String.class, planId);
    }

    /** Modules included in the tenant's current (active, trial or past-due) subscription plan. */
    public List<String> tenantPlanModules(UUID tenantId) {
        return jdbc.queryForList("""
                        SELECT spm.module_code FROM tenant_subscriptions ts
                        JOIN subscription_plan_modules spm ON spm.plan_id = ts.plan_id
                        WHERE ts.tenant_id = ? AND ts.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')
                          AND (ts.ends_at IS NULL OR ts.ends_at > now())
                        ORDER BY spm.module_code""",
                String.class, tenantId);
    }

    public SubscriptionLimits limits(UUID tenantId) {
        List<SubscriptionLimits> rows = jdbc.query("""
                        SELECT COALESCE(ts.override_max_organizations, p.max_organizations) AS max_orgs,
                               COALESCE(ts.override_max_companies, p.max_companies)         AS max_companies,
                               COALESCE(ts.override_max_stores, p.max_stores)               AS max_stores,
                               COALESCE(ts.override_max_users, p.max_users)                 AS max_users,
                               COALESCE(ts.override_storage_limit_mb, p.storage_limit_mb)   AS storage_mb
                        FROM tenant_subscriptions ts JOIN subscription_plans p ON p.id = ts.plan_id
                        WHERE ts.tenant_id = ? AND ts.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')
                          AND (ts.ends_at IS NULL OR ts.ends_at > now())""",
                (rs, i) -> new SubscriptionLimits((Integer) rs.getObject("max_orgs"), (Integer) rs.getObject("max_companies"),
                        (Integer) rs.getObject("max_stores"), (Integer) rs.getObject("max_users"),
                        (Integer) rs.getObject("storage_mb")), tenantId);
        if (rows.isEmpty()) {
            throw new BusinessException(HttpStatus.PAYMENT_REQUIRED, "SUBSCRIPTION_INACTIVE",
                    "The subscription for this account is not active");
        }
        return rows.get(0);
    }

    /*
     * Limit checks lock the tenant row (SELECT ... FOR UPDATE) so that concurrent creations
     * within one tenant are serialized and cannot exceed the plan limit together.
     * Must be called inside the transaction that creates the entities.
     */

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void assertCanAddOrganization(UUID tenantId) {
        lockTenant(tenantId);
        check(limits(tenantId).maxOrganizations(), countOrganizations(tenantId), 1, "organizations");
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void assertCanAddCompanies(UUID tenantId, int additional) {
        lockTenant(tenantId);
        check(limits(tenantId).maxCompanies(), countCompanies(tenantId), additional, "companies");
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void assertCanAddStores(UUID tenantId, int additional) {
        lockTenant(tenantId);
        check(limits(tenantId).maxStores(), countStores(tenantId), additional, "stores");
    }

    /**
     * Seats: distinct people who are members (active, suspended or invited) of any organization
     * of the tenant, plus pending unexpired invitations for people who are not members yet.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void assertCanAddUsers(UUID tenantId, int additional) {
        lockTenant(tenantId);
        check(limits(tenantId).maxUsers(), countUsers(tenantId), additional, "users");
    }

    private void lockTenant(UUID tenantId) {
        jdbc.queryForList("SELECT id FROM tenants WHERE id = ? FOR UPDATE", UUID.class, tenantId);
    }

    public SubscriptionSummary summary(UUID tenantId) {
        SubscriptionLimits limits = limits(tenantId);
        return jdbc.queryForObject("""
                        SELECT p.code, p.name, ts.status, ts.starts_at, ts.ends_at
                        FROM tenant_subscriptions ts JOIN subscription_plans p ON p.id = ts.plan_id
                        WHERE ts.tenant_id = ? AND ts.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')""",
                (rs, i) -> new SubscriptionSummary(rs.getString("code"), rs.getString("name"), rs.getString("status"),
                        rs.getTimestamp("starts_at").toInstant(),
                        rs.getTimestamp("ends_at") == null ? null : rs.getTimestamp("ends_at").toInstant(),
                        limits, countOrganizations(tenantId), countCompanies(tenantId), countStores(tenantId),
                        countUsers(tenantId)), tenantId);
    }

    private long countOrganizations(UUID tenantId) {
        return count("SELECT count(*) FROM organizations WHERE tenant_id = ? AND status <> 'CLOSED'", tenantId);
    }

    private long countCompanies(UUID tenantId) {
        return count("SELECT count(*) FROM companies WHERE tenant_id = ? AND status = 'ACTIVE'", tenantId);
    }

    private long countStores(UUID tenantId) {
        return count("SELECT count(*) FROM stores WHERE tenant_id = ? AND status = 'ACTIVE'", tenantId);
    }

    private long countUsers(UUID tenantId) {
        Long value = jdbc.queryForObject("""
                SELECT count(*) FROM (
                    SELECT lower(u.email) FROM organization_members om JOIN users u ON u.id = om.user_id
                    WHERE om.tenant_id = ? AND om.status IN ('ACTIVE', 'SUSPENDED', 'INVITED')
                    UNION
                    SELECT lower(i.email) FROM organization_invitations i
                    WHERE i.tenant_id = ? AND i.status = 'PENDING' AND i.expires_at > now()) seats""",
                Long.class, tenantId, tenantId);
        return value == null ? 0 : value;
    }

    private long count(String sql, UUID tenantId) {
        Long value = jdbc.queryForObject(sql, Long.class, tenantId);
        return value == null ? 0 : value;
    }

    private static void check(Integer limit, long used, int additional, String what) {
        if (limit != null && used + additional > limit) {
            throw BusinessException.limitExceeded("Your plan allows up to " + limit + " " + what
                    + " (currently " + used + "). Upgrade the subscription to add more.");
        }
    }

    private record TrialPlan(UUID id, Integer trialDays) {
    }
}
