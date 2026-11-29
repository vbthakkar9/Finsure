package com.finsure.dashboard;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.organization.OrganizationService;
import com.finsure.organization.dto.OrganizationDtos.ModuleDto;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.subscription.SubscriptionService;
import com.finsure.subscription.SubscriptionSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Owner dashboard for the selected scope: All stores (organization) or one store.
 * Only data that exists in this release is shown (structure, subscription, activity).
 * Sales/stock KPIs are added by those modules.
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    private final BusinessContextResolver contextResolver;
    private final CommonAuthorizationService authorizationService;
    private final SubscriptionService subscriptionService;
    private final OrganizationService organizationService;
    private final NamedParameterJdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public OwnerDashboard ownerDashboard() {
        AuthorizedContext ctx = contextResolver.resolve(SecurityUtils.currentUserId());
        Set<UUID> accessible = authorizationService.accessibleStoreIds(ctx);
        Set<String> perms = authorizationService.effectivePermissions(ctx);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("orgId", ctx.organizationId())
                .addValue("storeId", ctx.storeId(), java.sql.Types.OTHER);

        List<StoreRow> stores = new ArrayList<>(jdbc.query("""
                        SELECT s.id, s.code, s.name, s.city, s.state_code, g.gstin, s.status
                        FROM stores s
                        LEFT JOIN organization_gst_registrations g ON g.id = s.gst_registration_id
                        WHERE s.organization_id = :orgId
                          AND (CAST(:storeId AS uuid) IS NULL OR s.id = :storeId)
                        ORDER BY s.name""", params,
                (rs, i) -> new StoreRow(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                        rs.getString("city"), rs.getString("state_code"), rs.getString("gstin"), rs.getString("status"))));
        stores.removeIf(s -> !accessible.contains(s.id()));

        Long gstRegistrations = jdbc.queryForObject("""
                SELECT count(*) FROM organization_gst_registrations WHERE organization_id = :orgId AND status = 'ACTIVE'""",
                params, Long.class);
        Long members = jdbc.queryForObject("""
                SELECT count(*) FROM organization_members WHERE organization_id = :orgId AND status = 'ACTIVE'""",
                params, Long.class);

        Map<String, Long> byState = new TreeMap<>();
        stores.forEach(s -> byState.merge(s.stateCode() == null ? "NA" : s.stateCode(), 1L, Long::sum));

        Kpis kpis = new Kpis(stores.size(), stores.stream().filter(s -> "ACTIVE".equals(s.status())).count(),
                gstRegistrations == null ? 0 : gstRegistrations, members == null ? 0 : members);

        boolean orgLevel = ctx.storeId() == null;
        SubscriptionSummary subscription = orgLevel && perms.contains("SUBSCRIPTION_VIEW")
                ? subscriptionService.summary(ctx.tenantId()) : null;
        List<Activity> activity = perms.contains("AUDIT_VIEW") ? recentActivity(params) : List.of();
        List<ModuleDto> modules = organizationService.modules(ctx.organizationId());

        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("level", ctx.level().name());
        scope.put("organizationId", ctx.organizationId());
        scope.put("storeId", ctx.storeId());

        return new OwnerDashboard(scope, kpis,
                byState.entrySet().stream().map(e -> new StateCount(e.getKey(), e.getValue())).toList(),
                stores, modules, subscription, activity);
    }

    private List<Activity> recentActivity(MapSqlParameterSource params) {
        return jdbc.query("""
                        SELECT a.id, a.action, a.entity_type, a.created_at, p.full_name AS actor_name, s.name AS store_name
                        FROM audit_logs a
                        LEFT JOIN user_profiles p ON p.user_id = a.actor_user_id
                        LEFT JOIN stores s ON s.id = a.store_id
                        WHERE a.organization_id = :orgId AND a.category IN ('DATA', 'CONFIGURATION', 'AUTH')
                          AND (CAST(:storeId AS uuid) IS NULL OR a.store_id = :storeId)
                        ORDER BY a.created_at DESC LIMIT 10""", params,
                (rs, i) -> new Activity(rs.getObject("id", UUID.class), rs.getString("action"),
                        rs.getString("entity_type"), rs.getString("actor_name"), rs.getString("store_name"),
                        rs.getTimestamp("created_at").toInstant()));
    }

    public record StoreRow(UUID id, String code, String name, String city, String stateCode, String gstin, String status) {
    }

    public record Kpis(long stores, long activeStores, long gstRegistrations, long members) {
    }

    public record StateCount(String stateCode, long stores) {
    }

    public record Activity(UUID id, String action, String entityType, String actorName, String storeName,
                           Instant createdAt) {
    }

    public record OwnerDashboard(Map<String, Object> scope, Kpis kpis, List<StateCount> storesByState,
                                 List<StoreRow> stores, List<ModuleDto> modules, SubscriptionSummary subscription,
                                 List<Activity> recentActivity) {
    }
}
