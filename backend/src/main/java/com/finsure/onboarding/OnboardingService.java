package com.finsure.onboarding;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresRequest;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresResponse;
import com.finsure.onboarding.dto.OnboardingDtos.OnboardingStatus;
import com.finsure.onboarding.dto.OnboardingDtos.Step;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.store.StoreService;
import com.finsure.store.dto.StoreDtos.StoreDetails;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.entity.Store;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Onboarding of an existing organization: adding several stores at once and the setup
 * checklist. Tenants themselves are created by platform administrators.
 */
@Service
@RequiredArgsConstructor
public class OnboardingService {

    private final StoreService storeService;
    private final SubscriptionService subscriptionService;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final JdbcTemplate jdbc;

    /** Adds one or more stores to the selected organization in one transaction. */
    @Transactional
    public AddStoresResponse addStores(AddStoresRequest request) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "STORE_MANAGE");
        subscriptionService.assertCanAddStores(ctx.tenantId(), request.stores().size());
        List<Store> created = new ArrayList<>();
        for (StoreDetails details : request.stores()) {
            created.add(storeService.createInternal(ctx.tenantId(), ctx.organizationId(), details));
        }
        List<StoreDto> dtos = created.stream().map(s -> storeService.get(s.getId())).toList();
        return new AddStoresResponse(dtos);
    }

    @Transactional(readOnly = true)
    public OnboardingStatus status() {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "ORG_VIEW");
        UUID orgId = ctx.organizationId();
        long gst = count("SELECT count(*) FROM organization_gst_registrations WHERE organization_id = ? AND status = 'ACTIVE'", orgId);
        long stores = count("SELECT count(*) FROM stores WHERE organization_id = ? AND status = 'ACTIVE'", orgId);
        long profile = count("""
                SELECT count(*) FROM organizations WHERE id = ?
                AND address_line1 IS NOT NULL AND city IS NOT NULL AND state_code IS NOT NULL""", orgId);
        long prefix = count("""
                SELECT count(*) FROM configuration_values v JOIN configuration_definitions d ON d.id = v.definition_id
                WHERE d.config_key = 'billing.invoice_prefix' AND v.tenant_id = ?
                  AND ((v.scope_type = 'ORGANIZATION' AND v.scope_id = ?)
                    OR (v.scope_type = 'STORE' AND v.scope_id IN (SELECT id FROM stores WHERE organization_id = ?)))""",
                ctx.tenantId(), orgId, orgId);
        List<Step> steps = List.of(
                new Step("ORGANIZATION_PROFILE", "Complete the organization address", profile > 0),
                new Step("GST_REGISTRATION", "Add a GST registration", gst > 0),
                new Step("STORES", "Add your stores", stores > 0),
                new Step("INVOICE_PREFIX", "Set an invoice number prefix", prefix > 0));
        return new OnboardingStatus(orgId, gst, stores, steps, steps.stream().allMatch(Step::done));
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }
}
