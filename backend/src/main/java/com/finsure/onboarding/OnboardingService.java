package com.finsure.onboarding;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.company.CompanyService;
import com.finsure.company.entity.Company;
import com.finsure.company.repository.CompanyRepository;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresRequest;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresResponse;
import com.finsure.onboarding.dto.OnboardingDtos.OnboardingStatus;
import com.finsure.onboarding.dto.OnboardingDtos.Step;
import com.finsure.onboarding.dto.OnboardingDtos.StoreItem;
import com.finsure.organization.ModuleAccess;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.store.StoreService;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.entity.Store;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Multi-store onboarding of an existing organization (tenants themselves are created by platform
 * administrators, see {@code PlatformTenantService}).
 */
@Service
@RequiredArgsConstructor
public class OnboardingService {

    private final CompanyRepository companyRepository;
    private final CompanyService companyService;
    private final StoreService storeService;
    private final SubscriptionService subscriptionService;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final JdbcTemplate jdbc;
    private final ModuleAccess moduleAccess;

    /** Adds one or more stores (optionally with new companies) to the selected organization. */
    @Transactional
    public AddStoresResponse addStores(AddStoresRequest request) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "STORE_MANAGE");

        long newCompanyCount = request.stores().stream()
                .filter(i -> i.companyId() == null && i.newCompany() != null)
                .map(i -> i.newCompany().name().trim().toLowerCase(Locale.ROOT)).distinct().count();
        if (newCompanyCount > 0) {
            authorizationService.require(ctx, "COMPANY_MANAGE");
            // Registration always creates the first company, so any new company here is an additional one.
            moduleAccess.requireFeature(ctx.organizationId(), "MULTI_COMPANY",
                    "Multiple companies are turned off for this organization. Add the stores to the existing company.");
            subscriptionService.assertCanAddCompanies(ctx.tenantId(), (int) newCompanyCount);
        }
        subscriptionService.assertCanAddStores(ctx.tenantId(), request.stores().size());

        Map<String, Company> createdCompanies = new HashMap<>();
        List<Store> created = new ArrayList<>();
        for (StoreItem item : request.stores()) {
            Company company = resolveCompany(ctx, item, createdCompanies);
            created.add(storeService.createInternal(company, item.store()));
        }
        List<StoreDto> dtos = created.stream().map(s -> storeService.get(s.getId())).toList();
        return new AddStoresResponse(dtos, createdCompanies.size());
    }

    @Transactional(readOnly = true)
    public OnboardingStatus status() {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "ORG_VIEW");
        UUID orgId = ctx.organizationId();
        long companies = count("SELECT count(*) FROM companies WHERE organization_id = ? AND status = 'ACTIVE'", orgId);
        long gst = count("""
                SELECT count(*) FROM company_gst_registrations g JOIN companies c ON c.id = g.company_id
                WHERE c.organization_id = ? AND g.status = 'ACTIVE'""", orgId);
        long stores = count("SELECT count(*) FROM stores WHERE organization_id = ? AND status = 'ACTIVE'", orgId);
        long profile = count("""
                SELECT count(*) FROM organization_settings WHERE organization_id = ?
                AND address_line1 IS NOT NULL AND city IS NOT NULL AND state_code IS NOT NULL""", orgId);
        long prefix = count("""
                SELECT count(*) FROM configuration_values v JOIN configuration_definitions d ON d.id = v.definition_id
                WHERE d.config_key = 'billing.invoice_prefix' AND v.tenant_id = ?
                  AND ((v.scope_type = 'ORGANIZATION' AND v.scope_id = ?)
                    OR (v.scope_type = 'COMPANY' AND v.scope_id IN (SELECT id FROM companies WHERE organization_id = ?))
                    OR (v.scope_type = 'STORE' AND v.scope_id IN (SELECT id FROM stores WHERE organization_id = ?)))""",
                ctx.tenantId(), orgId, orgId, orgId);
        List<Step> steps = List.of(
                new Step("ORGANIZATION_PROFILE", "Complete organization address", profile > 0),
                new Step("GST_REGISTRATION", "Add a GST registration", gst > 0),
                new Step("STORES", "Add your stores", stores > 0),
                new Step("INVOICE_PREFIX", "Set an invoice number prefix", prefix > 0));
        return new OnboardingStatus(orgId, companies, gst, stores, steps, steps.stream().allMatch(Step::done));
    }

    private Company resolveCompany(AuthorizedContext ctx, StoreItem item, Map<String, Company> createdCompanies) {
        if (item.companyId() != null) {
            return companyRepository.findByIdAndOrganizationId(item.companyId(), ctx.organizationId())
                    .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.COMPANY, item.companyId()));
        }
        if (item.newCompany() != null) {
            String key = item.newCompany().name().trim().toLowerCase(Locale.ROOT);
            Company existing = createdCompanies.get(key);
            if (existing != null) {
                return existing;
            }
            Company company = companyService.createInternal(ctx.tenantId(), ctx.organizationId(), item.newCompany());
            createdCompanies.put(key, company);
            return company;
        }
        List<Company> companies = companyRepository.findByOrganizationIdOrderByName(ctx.organizationId());
        if (companies.size() == 1) {
            return companies.get(0);
        }
        throw BusinessException.badRequest("COMPANY_REQUIRED", "Choose the company for store '" + item.store().name() + "'");
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

}
