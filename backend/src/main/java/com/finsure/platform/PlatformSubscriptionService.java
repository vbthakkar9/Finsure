package com.finsure.platform;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.common.exception.BusinessException;
import com.finsure.platform.dto.PlatformDtos.LimitsRequest;
import com.finsure.platform.dto.PlatformDtos.PaymentInput;
import com.finsure.platform.dto.PlatformDtos.RenewRequest;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.Date;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Subscription administration: renewals and plan changes (new periods), recorded payments,
 * per-tenant limit overrides and cancellation. There is no payment gateway; payments are
 * recorded by platform administrators and cannot be edited or deleted.
 */
@Service
@RequiredArgsConstructor
public class PlatformSubscriptionService {

    private final JdbcTemplate jdbc;
    private final PlatformGuard guard;
    private final PlatformCalendar calendar;
    private final SubscriptionService subscriptionService;
    private final AuditService auditService;

    /**
     * Adds a period. Without a start date it starts when the current period ends (or now when the
     * subscription has ended). A plan without some of the tenant's enabled modules disables them for
     * all organizations of the tenant (data is kept).
     */
    @Transactional
    public UUID renew(UUID tenantId, RenewRequest request) {
        UUID actor = guard.require();
        requireTenant(tenantId);
        requireActivePlan(request.planId());
        Instant start;
        if (request.startDate() != null) {
            start = calendar.startOf(request.startDate());
        } else {
            start = latestEnd(tenantId).filter(end -> end.isAfter(Instant.now())).orElse(Instant.now());
        }
        Instant end = calendar.endAfter(request.endDate());
        UUID periodId = subscriptionService.createPeriod(tenantId, request.planId(), start, end,
                trim(request.notes()), actor);
        if (request.payment() != null) {
            insertPayment(tenantId, periodId, request.payment(), actor);
        }
        List<String> disabled = disableModulesOutsidePlan(tenantId, request.planId(), actor);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("periodId", periodId);
        details.put("planId", request.planId());
        details.put("startsAt", start.toString());
        details.put("endsAt", end.toString());
        details.put("modulesDisabled", disabled);
        audit(tenantId, actor, "SUBSCRIPTION_RENEWED", details);
        return periodId;
    }

    @Transactional
    public UUID recordPayment(UUID tenantId, UUID periodId, PaymentInput payment) {
        UUID actor = guard.require();
        subscriptionService.period(tenantId, periodId).orElseThrow(() -> BusinessException.notFound("Subscription period"));
        return insertPayment(tenantId, periodId, payment, actor);
    }

    /** Sets per-tenant limit overrides on the period in force (null = plan value). */
    @Transactional
    public void setLimits(UUID tenantId, LimitsRequest request) {
        UUID actor = guard.require();
        SubscriptionService.Period current = subscriptionService.current(tenantId)
                .orElseThrow(() -> BusinessException.badRequest("NO_CURRENT_PERIOD",
                        "Limits apply to the current period. Renew the subscription first."));
        jdbc.update("""
                        UPDATE tenant_subscriptions SET override_max_organizations = ?, override_max_companies = ?,
                               override_max_stores = ?, override_max_users = ?, override_storage_limit_mb = ?,
                               updated_at = now(), updated_by = ?, version = version + 1
                        WHERE id = ?""",
                request.maxOrganizations(), request.maxCompanies(), request.maxStores(), request.maxUsers(),
                request.storageLimitMb(), actor, current.id());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("periodId", current.id());
        details.put("before", current.overrides());
        details.put("after", request);
        audit(tenantId, actor, "SUBSCRIPTION_LIMITS_CHANGED", details);
    }

    /** Cancels the period in force: the tenant becomes read-only on the next request. */
    @Transactional
    public void cancel(UUID tenantId, String reason) {
        UUID actor = guard.require();
        SubscriptionService.Period current = subscriptionService.current(tenantId)
                .orElseThrow(() -> BusinessException.badRequest("NO_CURRENT_PERIOD", "There is no subscription period in force"));
        String note = StringUtils.hasText(reason) ? "Cancelled: " + reason.trim() : "Cancelled";
        jdbc.update("""
                        UPDATE tenant_subscriptions SET status = 'CANCELLED',
                               notes = CASE WHEN notes IS NULL THEN ? ELSE notes || ' · ' || ? END,
                               updated_at = now(), updated_by = ?, version = version + 1
                        WHERE id = ?""", note, note, actor, current.id());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("periodId", current.id());
        details.put("reason", trim(reason));
        audit(tenantId, actor, "SUBSCRIPTION_CANCELLED", details);
    }

    // ------------------------------------------------------------------ shared with tenant creation

    public void requireActivePlan(UUID planId) {
        Boolean active = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM subscription_plans WHERE id = ? AND is_active)",
                Boolean.class, planId);
        if (!Boolean.TRUE.equals(active)) {
            throw BusinessException.badRequest("PLAN_NOT_AVAILABLE", "Choose an active subscription plan");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UUID insertPayment(UUID tenantId, UUID periodId, PaymentInput p, UUID actor) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO subscription_payments (tenant_id, tenant_subscription_id, amount, paid_on, method,
                                                           reference, notes, recorded_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""", UUID.class,
                tenantId, periodId, p.amount(), Date.valueOf(p.paidOn()), p.method(), trim(p.reference()), trim(p.notes()), actor);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("paymentId", id);
        details.put("periodId", periodId);
        details.put("amount", p.amount());
        details.put("method", p.method());
        details.put("reference", trim(p.reference()));
        audit(tenantId, actor, "SUBSCRIPTION_PAYMENT_RECORDED", details);
        return id;
    }

    // ------------------------------------------------------------------ helpers

    private Optional<Instant> latestEnd(UUID tenantId) {
        return jdbc.query("""
                        SELECT max(ends_at) AS end_at FROM tenant_subscriptions
                        WHERE tenant_id = ? AND status IN ('TRIAL', 'ACTIVE', 'PAST_DUE')""",
                (rs, i) -> rs.getTimestamp("end_at") == null ? null : rs.getTimestamp("end_at").toInstant(), tenantId)
                .stream().filter(java.util.Objects::nonNull).findFirst();
    }

    private List<String> disableModulesOutsidePlan(UUID tenantId, UUID planId, UUID actor) {
        Set<String> planModules = new HashSet<>(subscriptionService.planModules(planId));
        List<Map<String, Object>> enabled = jdbc.queryForList("""
                SELECT om.id, om.organization_id, om.module_code FROM organization_modules om
                JOIN module_definitions md ON md.code = om.module_code AND NOT md.is_core
                WHERE om.tenant_id = ? AND om.enabled""", tenantId);
        Set<String> disabled = new java.util.TreeSet<>();
        for (Map<String, Object> row : enabled) {
            String module = (String) row.get("module_code");
            if (!planModules.contains(module)) {
                jdbc.update("""
                        UPDATE organization_modules SET enabled = FALSE, disabled_at = now(), updated_at = now(),
                               updated_by = ?, version = version + 1 WHERE id = ?""", actor, row.get("id"));
                disabled.add(module);
            }
        }
        return List.copyOf(disabled);
    }

    private void requireTenant(UUID tenantId) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM tenants WHERE id = ?)", Boolean.class, tenantId);
        if (!Boolean.TRUE.equals(exists)) {
            throw BusinessException.notFound("Tenant");
        }
    }

    private void audit(UUID tenantId, UUID actor, String action, Map<String, Object> details) {
        auditService.record(AuditEvent.builder().tenantId(tenantId).actorUserId(actor).category(AuditCategory.SECURITY)
                .action(action).entityType("tenant_subscription").details(details).build());
    }

    private static String trim(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
