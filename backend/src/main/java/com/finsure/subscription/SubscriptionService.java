package com.finsure.subscription;

import com.finsure.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tenant subscriptions, plan limits and module entitlements.
 *
 * <p>A tenant has a series of subscription periods ({@code tenant_subscriptions}). The <b>current</b>
 * period is the one covering now with status TRIAL, ACTIVE or PAST_DUE. Without a current period
 * the tenant is read-only: read permissions keep working, everything else is refused (see
 * {@code AuthorizationRepository}). Periods are created by platform administrators.
 */
@Service
@RequiredArgsConstructor
public class SubscriptionService {

    /** SQL condition (alias {@code ts}) for a period that is in force right now. */
    /** Padded with spaces because text blocks drop trailing spaces where this is concatenated. */
    public static final String CURRENT_PERIOD_CONDITION = " ts.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE') AND ts.starts_at <= now()"
            + " AND (ts.ends_at IS NULL OR ts.ends_at > now()) ";

    private static final String PERIOD_SELECT = """
            SELECT ts.id, ts.tenant_id, ts.plan_id, p.code AS plan_code, p.name AS plan_name, ts.status, ts.starts_at,
                   ts.ends_at, ts.notes, ts.created_at,
                   ts.override_max_organizations, ts.override_max_companies, ts.override_max_stores,
                   ts.override_max_users, ts.override_storage_limit_mb,
                   COALESCE(ts.override_max_organizations, p.max_organizations) AS max_orgs,
                   COALESCE(ts.override_max_companies, p.max_companies)         AS max_companies,
                   COALESCE(ts.override_max_stores, p.max_stores)               AS max_stores,
                   COALESCE(ts.override_max_users, p.max_users)                 AS max_users,
                   COALESCE(ts.override_storage_limit_mb, p.storage_limit_mb)   AS storage_mb
            FROM tenant_subscriptions ts JOIN subscription_plans p ON p.id = ts.plan_id
            """;

    private final JdbcTemplate jdbc;

    // ------------------------------------------------------------------ periods

    /** The period in force now, if any. */
    public Optional<Period> current(UUID tenantId) {
        return jdbc.query(PERIOD_SELECT + " WHERE ts.tenant_id = ? AND " + CURRENT_PERIOD_CONDITION
                + " ORDER BY ts.starts_at DESC LIMIT 1", PERIOD_MAPPER, tenantId).stream().findFirst();
    }

    /** The most recent period that has started (current or ended), if any. */
    public Optional<Period> latestStarted(UUID tenantId) {
        return jdbc.query(PERIOD_SELECT + " WHERE ts.tenant_id = ? AND ts.starts_at <= now()"
                + " ORDER BY ts.starts_at DESC LIMIT 1", PERIOD_MAPPER, tenantId).stream().findFirst();
    }

    /** All periods of the tenant, newest first. */
    public List<Period> periods(UUID tenantId) {
        return jdbc.query(PERIOD_SELECT + " WHERE ts.tenant_id = ? ORDER BY ts.starts_at DESC", PERIOD_MAPPER, tenantId);
    }

    public Optional<Period> period(UUID tenantId, UUID periodId) {
        return jdbc.query(PERIOD_SELECT + " WHERE ts.tenant_id = ? AND ts.id = ?", PERIOD_MAPPER, tenantId, periodId)
                .stream().findFirst();
    }

    public boolean isActive(UUID tenantId) {
        return current(tenantId).isPresent();
    }

    /** True when the organization's tenant has a period in force (used for read-only mode). */
    public boolean isOrganizationActive(UUID orgId) {
        Boolean active = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM organizations o JOIN tenant_subscriptions ts ON ts.tenant_id = o.tenant_id
                               WHERE o.id = ? AND """ + CURRENT_PERIOD_CONDITION + ")", Boolean.class, orgId);
        return Boolean.TRUE.equals(active);
    }

    public SubscriptionState state(UUID tenantId) {
        if (current(tenantId).isPresent()) {
            return SubscriptionState.ACTIVE;
        }
        return latestStarted(tenantId).isPresent() ? SubscriptionState.ENDED : SubscriptionState.NONE;
    }

    /**
     * Inserts a subscription period. Periods of one tenant must not overlap; the tenant row is
     * locked so concurrent renewals are serialized. Must run inside the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID createPeriod(UUID tenantId, UUID planId, Instant startsAt, Instant endsAt, String notes, UUID actor) {
        lockTenant(tenantId);
        if (endsAt != null && !endsAt.isAfter(startsAt)) {
            throw BusinessException.badRequest("INVALID_PERIOD", "The end must be after the start");
        }
        Boolean overlaps = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM tenant_subscriptions ts
                                       WHERE ts.tenant_id = ? AND ts.status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')
                                         AND ts.starts_at < COALESCE(CAST(? AS timestamptz), 'infinity'::timestamptz)
                                         AND COALESCE(ts.ends_at, 'infinity'::timestamptz) > CAST(? AS timestamptz))""",
                Boolean.class, tenantId, endsAt == null ? null : Timestamp.from(endsAt), Timestamp.from(startsAt));
        if (Boolean.TRUE.equals(overlaps)) {
            throw BusinessException.conflict("PERIOD_OVERLAP",
                    "This period overlaps an existing subscription period. Start it when the current one ends.");
        }
        return jdbc.queryForObject("""
                        INSERT INTO tenant_subscriptions (tenant_id, plan_id, status, starts_at, ends_at, notes, created_by, updated_by)
                        VALUES (?, ?, 'ACTIVE', ?, ?, ?, ?, ?) RETURNING id""",
                UUID.class, tenantId, planId, Timestamp.from(startsAt), endsAt == null ? null : Timestamp.from(endsAt),
                notes, actor, actor);
    }

    public List<String> planModules(UUID planId) {
        return jdbc.queryForList("SELECT module_code FROM subscription_plan_modules WHERE plan_id = ? ORDER BY module_code",
                String.class, planId);
    }

    /** Modules included in the plan of the tenant's current period (empty when none is in force). */
    public List<String> tenantPlanModules(UUID tenantId) {
        return current(tenantId).map(p -> planModules(p.planId())).orElse(List.of());
    }

    /** Effective limits of the current period. Throws 402 SUBSCRIPTION_ENDED when none is in force. */
    public SubscriptionLimits limits(UUID tenantId) {
        return current(tenantId).map(Period::limits).orElseThrow(SubscriptionService::ended);
    }

    public static BusinessException ended() {
        return new BusinessException(HttpStatus.PAYMENT_REQUIRED, "SUBSCRIPTION_ENDED",
                "The subscription has ended. Data is read-only until it is renewed.");
    }

    /*
     * Limit checks lock the tenant row (SELECT ... FOR UPDATE) so that concurrent creations
     * within one tenant are serialized and cannot exceed the plan limit together.
     * Must be called inside the transaction that creates the entities.
     */

    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCanAddOrganization(UUID tenantId) {
        lockTenant(tenantId);
        check(limits(tenantId).maxOrganizations(), countOrganizations(tenantId), 1, "organizations");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCanAddCompanies(UUID tenantId, int additional) {
        lockTenant(tenantId);
        check(limits(tenantId).maxCompanies(), countCompanies(tenantId), additional, "companies");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCanAddStores(UUID tenantId, int additional) {
        lockTenant(tenantId);
        check(limits(tenantId).maxStores(), countStores(tenantId), additional, "stores");
    }

    /**
     * Seats: distinct people who are members (active, suspended or invited) of any organization
     * of the tenant, plus pending unexpired invitations for people who are not members yet.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void assertCanAddUsers(UUID tenantId, int additional) {
        lockTenant(tenantId);
        check(limits(tenantId).maxUsers(), countUsers(tenantId), additional, "users");
    }

    public void lockTenant(UUID tenantId) {
        jdbc.queryForList("SELECT id FROM tenants WHERE id = ? FOR UPDATE", UUID.class, tenantId);
    }

    /**
     * Plan and usage for the tenant. Never throws for an ended subscription: then the last period
     * is described with state ENDED (null when the tenant never had one).
     */
    public SubscriptionSummary summary(UUID tenantId) {
        Optional<Period> current = current(tenantId);
        Optional<Period> shown = current.isPresent() ? current : latestStarted(tenantId);
        Usage usage = usage(tenantId);
        if (shown.isEmpty()) {
            return new SubscriptionSummary(null, null, "NONE", null, null, null, usage.organizations(), usage.companies(),
                    usage.stores(), usage.users(), SubscriptionState.NONE, true);
        }
        Period p = shown.get();
        SubscriptionState state = current.isPresent() ? SubscriptionState.ACTIVE : SubscriptionState.ENDED;
        return new SubscriptionSummary(p.planCode(), p.planName(), current.isPresent() ? p.status() : "ENDED",
                p.startsAt(), p.endsAt(), p.limits(), usage.organizations(), usage.companies(), usage.stores(),
                usage.users(), state, state != SubscriptionState.ACTIVE);
    }

    public Usage usage(UUID tenantId) {
        return new Usage(countOrganizations(tenantId), countCompanies(tenantId), countStores(tenantId), countUsers(tenantId));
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

    private static final RowMapper<Period> PERIOD_MAPPER = (rs, i) -> new Period(
            rs.getObject("id", UUID.class), rs.getObject("tenant_id", UUID.class), rs.getObject("plan_id", UUID.class),
            rs.getString("plan_code"), rs.getString("plan_name"), rs.getString("status"),
            rs.getTimestamp("starts_at").toInstant(),
            rs.getTimestamp("ends_at") == null ? null : rs.getTimestamp("ends_at").toInstant(),
            rs.getString("notes"), rs.getTimestamp("created_at").toInstant(),
            new SubscriptionLimits((Integer) rs.getObject("max_orgs"), (Integer) rs.getObject("max_companies"),
                    (Integer) rs.getObject("max_stores"), (Integer) rs.getObject("max_users"),
                    (Integer) rs.getObject("storage_mb")),
            new SubscriptionLimits((Integer) rs.getObject("override_max_organizations"),
                    (Integer) rs.getObject("override_max_companies"), (Integer) rs.getObject("override_max_stores"),
                    (Integer) rs.getObject("override_max_users"), (Integer) rs.getObject("override_storage_limit_mb")));

    /**
     * One subscription period.
     *
     * @param limits    effective limits (override, else plan; null = unlimited)
     * @param overrides per-tenant overrides only (null = plan value applies)
     */
    public record Period(UUID id, UUID tenantId, UUID planId, String planCode, String planName, String status,
                         Instant startsAt, Instant endsAt, String notes, Instant createdAt,
                         SubscriptionLimits limits, SubscriptionLimits overrides) {
    }

    public record Usage(long organizations, long companies, long stores, long users) {
    }
}
