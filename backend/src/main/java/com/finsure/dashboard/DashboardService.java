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
 * Owner dashboard for the selected scope: All stores (organization), one company, or one store.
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
                .addValue("companyId", ctx.companyId(), java.sql.Types.OTHER)
                .addValue("storeId", ctx.storeId(), java.sql.Types.OTHER);

        List<StoreRow> stores = new ArrayList<>(jdbc.query("""
                        SELECT s.id, s.code, s.name, c.id AS company_id, c.name AS company_name, s.city, s.state_code,
                               g.gstin, s.warehouse_enabled, s.status,
                               (SELECT count(*) FROM branches b WHERE b.store_id = s.id AND b.status = 'ACTIVE') AS branches
                        FROM stores s
                        JOIN companies c ON c.id = s.company_id
                        LEFT JOIN company_gst_registrations g ON g.id = s.gst_registration_id
                        WHERE s.organization_id = :orgId
                          AND (CAST(:companyId AS uuid) IS NULL OR s.company_id = :companyId)
                          AND (CAST(:storeId AS uuid) IS NULL OR s.id = :storeId)
                        ORDER BY c.name, s.name""", params,
                (rs, i) -> new StoreRow(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                        rs.getObject("company_id", UUID.class), rs.getString("company_name"), rs.getString("city"),
                        rs.getString("state_code"), rs.getString("gstin"), rs.getBoolean("warehouse_enabled"),
                        rs.getString("status"), rs.getLong("branches"))));
        stores.removeIf(s -> !accessible.contains(s.id()));

        // Visible companies: companies of visible stores plus companies with full access (even without stores).
        Set<UUID> companyIds = new java.util.HashSet<>();
        stores.forEach(s -> companyIds.add(s.companyId()));
        if (ctx.storeId() == null) {
            Set<UUID> full = authorizationService.fullyAccessibleCompanyIds(ctx);
            full.stream().filter(id -> ctx.companyId() == null || ctx.companyId().equals(id)).forEach(companyIds::add);
        }
        long companies = companyIds.size();
        Long gstRegistrations = jdbc.queryForObject("""
                SELECT count(*) FROM company_gst_registrations g JOIN companies c ON c.id = g.company_id
                WHERE c.organization_id = :orgId AND g.status = 'ACTIVE'
                  AND (CAST(:companyId AS uuid) IS NULL OR c.id = :companyId)""", params, Long.class);
        Long members = jdbc.queryForObject("""
                SELECT count(*) FROM organization_members WHERE organization_id = :orgId AND status = 'ACTIVE'""",
                params, Long.class);

        Map<String, Long> byState = new TreeMap<>();
        stores.forEach(s -> byState.merge(s.stateCode() == null ? "NA" : s.stateCode(), 1L, Long::sum));

        Kpis kpis = new Kpis(companies, stores.size(), stores.stream().filter(s -> "ACTIVE".equals(s.status())).count(),
                stores.stream().filter(StoreRow::warehouseEnabled).count(),
                stores.stream().mapToLong(StoreRow::branches).sum(),
                gstRegistrations == null ? 0 : gstRegistrations, members == null ? 0 : members);

        boolean orgLevel = ctx.companyId() == null;
        SubscriptionSummary subscription = orgLevel && perms.contains("SUBSCRIPTION_VIEW")
                ? subscriptionService.summary(ctx.tenantId()) : null;
        List<Activity> activity = perms.contains("AUDIT_VIEW") ? recentActivity(params) : List.of();
        List<ModuleDto> modules = organizationService.modules(ctx.organizationId());

        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("level", ctx.level().name());
        scope.put("organizationId", ctx.organizationId());
        scope.put("companyId", ctx.companyId());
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
                          AND (CAST(:companyId AS uuid) IS NULL OR a.company_id = :companyId)
                          AND (CAST(:storeId AS uuid) IS NULL OR a.store_id = :storeId)
                        ORDER BY a.created_at DESC LIMIT 10""", params,
                (rs, i) -> new Activity(rs.getObject("id", UUID.class), rs.getString("action"),
                        rs.getString("entity_type"), rs.getString("actor_name"), rs.getString("store_name"),
                        rs.getTimestamp("created_at").toInstant()));
    }

    public record StoreRow(UUID id, String code, String name, UUID companyId, String companyName, String city,
                           String stateCode, String gstin, boolean warehouseEnabled, String status, long branches) {
    }

    public record Kpis(long companies, long stores, long activeStores, long warehouseEnabledStores, long branches,
                       long gstRegistrations, long members) {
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
