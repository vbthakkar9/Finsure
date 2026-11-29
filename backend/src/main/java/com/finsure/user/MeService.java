package com.finsure.user;

import com.finsure.authorization.AuthorizationRepository;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.configuration.dto.EffectiveConfigDto;
import lombok.RequiredArgsConstructor;
import com.finsure.subscription.SubscriptionService;
import com.finsure.subscription.SubscriptionState;
import com.finsure.subscription.SubscriptionSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Builds the business-context tree used by the organization/company/store selector, and the
 * effective permissions of a selected context (for UI gating only; the API always re-checks).
 */
@Service
@RequiredArgsConstructor
public class MeService {

    private final AuthorizationRepository authorizationRepository;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final ConfigurationService configurationService;
    private final JdbcTemplate jdbc;
    private final SubscriptionService subscriptionService;

    @Transactional(readOnly = true)
    public List<OrgNode> contextTree(UUID userId) {
        List<OrgNode> result = new ArrayList<>();
        for (UUID orgId : authorizationRepository.activeOrganizationIds(userId)) {
            AuthorizedContext ctx = contextResolver.forOrganization(userId, orgId).orElse(null);
            if (ctx == null) {
                continue;
            }
            Set<UUID> stores = authorizationService.accessibleStoreIds(ctx);
            Set<UUID> fullCompanies = authorizationService.fullyAccessibleCompanyIds(ctx);
            boolean allStores = authorizationService.can(ctx, "DASHBOARD_VIEW");

            Map<String, Object> org = jdbc.queryForMap("""
                    SELECT o.name, om.is_owner FROM organizations o
                    JOIN organization_members om ON om.organization_id = o.id AND om.user_id = ?
                    WHERE o.id = ?""", userId, orgId);

            Map<UUID, CompanyNode> companies = new LinkedHashMap<>();
            jdbc.query("""
                            SELECT c.id AS company_id, c.name AS company_name, c.status AS company_status,
                                   s.id AS store_id, s.code, s.name AS store_name, s.city, s.state_code,
                                   s.warehouse_enabled, s.status AS store_status
                            FROM companies c LEFT JOIN stores s ON s.company_id = c.id
                            WHERE c.organization_id = ?
                            ORDER BY c.name, s.name""",
                    rs -> {
                        UUID companyId = rs.getObject("company_id", UUID.class);
                        UUID storeId = rs.getObject("store_id", UUID.class);
                        boolean companyVisible = fullCompanies.contains(companyId);
                        boolean storeVisible = storeId != null && stores.contains(storeId);
                        if (!companyVisible && !storeVisible) {
                            return;
                        }
                        CompanyNode node = companies.computeIfAbsent(companyId, id -> {
                            try {
                                return new CompanyNode(id, rs.getString("company_name"), rs.getString("company_status"),
                                        fullCompanies.contains(id), new ArrayList<>());
                            } catch (java.sql.SQLException e) {
                                throw new IllegalStateException(e);
                            }
                        });
                        if (storeVisible) {
                            node.stores().add(new StoreNode(storeId, rs.getString("code"), rs.getString("store_name"),
                                    rs.getString("city"), rs.getString("state_code"), rs.getBoolean("warehouse_enabled"),
                                    rs.getString("store_status")));
                        }
                    }, orgId);

            result.add(new OrgNode(orgId, (String) org.get("name"), Boolean.TRUE.equals(org.get("is_owner")),
                    allStores, new ArrayList<>(companies.values())));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public EffectivePermissions permissions(UUID userId) {
        AuthorizedContext ctx = contextResolver.resolve(userId);
        return new EffectivePermissions(ctx.organizationId(), ctx.companyId(), ctx.storeId(), ctx.level().name(),
                new TreeSet<>(authorizationService.effectivePermissions(ctx)));
    }

    /** Display preferences (GENERAL category) for any member of the selected context. */
    @Transactional(readOnly = true)
    public List<EffectiveConfigDto> preferences(UUID userId) {
        AuthorizedContext ctx = contextResolver.resolve(userId);
        return configurationService.effective(ConfigChain.of(ctx)).stream()
                .filter(c -> "GENERAL".equals(c.category()))
                .toList();
    }

    /**
     * Banner data for any member: ACTIVE with days left (shown when within the reminder window),
     * ENDED (read-only) or NONE.
     */
    @Transactional(readOnly = true)
    public SubscriptionBanner subscription(UUID userId) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(userId);
        SubscriptionSummary s = subscriptionService.summary(ctx.tenantId());
        Long daysLeft = null;
        if (s.state() == SubscriptionState.ACTIVE && s.endsAt() != null) {
            long seconds = java.time.Duration.between(java.time.Instant.now(), s.endsAt()).getSeconds();
            daysLeft = Math.max(0, (seconds + 86_399) / 86_400);
        }
        int window = 0;
        var days = configurationService.resolve("subscription.reminder_days", ConfigChain.PLATFORM).value();
        if (days != null && days.isArray()) {
            for (var d : days) {
                window = Math.max(window, d.asInt());
            }
        }
        return new SubscriptionBanner(s.state(), s.planName(), s.endsAt(), daysLeft, s.readOnly(),
                daysLeft != null && daysLeft <= window);
    }

    /** endsAt is exclusive (the last day of the period is the day before). */
    public record SubscriptionBanner(SubscriptionState state, String planName, java.time.Instant endsAt, Long daysLeft,
                                     boolean readOnly, boolean endingSoon) {
    }

    public record StoreNode(UUID id, String code, String name, String city, String stateCode, boolean warehouseEnabled,
                            String status) {
    }

    public record CompanyNode(UUID id, String name, String status, boolean fullAccess, List<StoreNode> stores) {
    }

    public record OrgNode(UUID id, String name, boolean owner, boolean canViewAllStores, List<CompanyNode> companies) {
    }

    public record EffectivePermissions(UUID organizationId, UUID companyId, UUID storeId, String level,
                                       Set<String> permissions) {
    }
}
