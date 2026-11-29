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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Builds the business-context tree used by the organization/store selector, and the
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
            Set<UUID> accessible = authorizationService.accessibleStoreIds(ctx);
            boolean allStores = authorizationRepository.hasOrganizationRole(userId, orgId);
            Map<String, Object> org = jdbc.queryForMap("""
                    SELECT o.name, om.is_owner FROM organizations o
                    JOIN organization_members om ON om.organization_id = o.id AND om.user_id = ?
                    WHERE o.id = ?""", userId, orgId);
            List<StoreNode> stores = jdbc.query("""
                            SELECT s.id, s.code, s.name, s.city, s.state_code, s.status
                            FROM stores s WHERE s.organization_id = ? ORDER BY s.name""",
                    (rs, i) -> new StoreNode(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"),
                            rs.getString("city"), rs.getString("state_code"), rs.getString("status")), orgId)
                    .stream().filter(s -> accessible.contains(s.id())).toList();
            result.add(new OrgNode(orgId, (String) org.get("name"), Boolean.TRUE.equals(org.get("is_owner")), allStores, stores));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public EffectivePermissions permissions(UUID userId) {
        AuthorizedContext ctx = contextResolver.resolve(userId);
        return new EffectivePermissions(ctx.organizationId(), ctx.storeId(), ctx.level().name(),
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

    public record StoreNode(UUID id, String code, String name, String city, String stateCode, String status) {
    }

    /** canViewAllStores = the user has an organization-level role ("All stores" can be selected). */
    public record OrgNode(UUID id, String name, boolean owner, boolean canViewAllStores, List<StoreNode> stores) {
    }

    public record EffectivePermissions(UUID organizationId, UUID storeId, String level,
                                       Set<String> permissions) {
    }
}
