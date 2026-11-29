package com.finsure.onboarding;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import com.finsure.company.CompanyService;
import com.finsure.company.dto.CompanyDtos.CreateCompanyRequest;
import com.finsure.company.entity.Company;
import com.finsure.company.repository.CompanyRepository;
import com.finsure.notification.NotificationService;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresRequest;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresResponse;
import com.finsure.onboarding.dto.OnboardingDtos.OnboardingStatus;
import com.finsure.onboarding.dto.OnboardingDtos.Step;
import com.finsure.onboarding.dto.OnboardingDtos.StoreItem;
import com.finsure.onboarding.dto.RegisterOwnerRequest;
import com.finsure.organization.ModuleAccess;
import com.finsure.organization.OrganizationService;
import com.finsure.organization.entity.Organization;
import com.finsure.security.authentication.AuthService;
import com.finsure.security.authentication.PasswordPolicy;
import com.finsure.security.authentication.dto.AuthDtos.MeResponse;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.store.StoreService;
import com.finsure.store.dto.StoreDtos.StoreDetails;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.entity.Store;
import com.finsure.subscription.SubscriptionService;
import com.finsure.tenant.Tenant;
import com.finsure.tenant.TenantRepository;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserProfile;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Owner registration and multi-store onboarding. Registration creates, in one transaction:
 * user + profile, tenant, trial subscription, organization (owner membership and OWNER role,
 * module entitlements), a company (optionally with its GSTIN) and the first store.
 */
@Service
@RequiredArgsConstructor
public class OnboardingService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final TenantRepository tenantRepository;
    private final CompanyRepository companyRepository;
    private final OrganizationService organizationService;
    private final CompanyService companyService;
    private final StoreService storeService;
    private final SubscriptionService subscriptionService;
    private final NotificationService notificationService;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final JdbcTemplate jdbc;
    private final ModuleAccess moduleAccess;

    public MeResponse registerOwner(RegisterOwnerRequest request, HttpServletRequest httpRequest) {
        passwordPolicy.validate(request.password());
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw BusinessException.conflict("EMAIL_TAKEN", "An account with this email already exists. Sign in instead.");
        }
        User user = transactionTemplate.execute(status -> createOwnerAccount(request, email));
        // Session is created after the registration transaction committed.
        authService.startSession(user, httpRequest, ClientInfo.from(httpRequest));
        return authService.me(user.getId());
    }

    private User createOwnerAccount(RegisterOwnerRequest request, String email) {
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setPasswordChangedAt(Instant.now());
        user = userRepository.saveAndFlush(user);

        UserProfile profile = new UserProfile();
        profile.setUserId(user.getId());
        profile.setFullName(request.fullName().trim());
        profile.setMobile(StringUtils.hasText(request.mobile()) ? request.mobile().trim() : null);
        profileRepository.save(profile);

        String businessName = request.businessName().trim();
        Tenant tenant = new Tenant();
        tenant.setName(businessName);
        tenant.setCode(tenantCode(businessName));
        tenant = tenantRepository.saveAndFlush(tenant);

        UUID planId = subscriptionService.startDefaultTrial(tenant.getId());
        Organization org = organizationService.createInternal(tenant.getId(), businessName, user.getId(),
                subscriptionService.planModules(planId));

        subscriptionService.assertCanAddCompanies(tenant.getId(), 1);
        String companyName = StringUtils.hasText(request.companyName()) ? request.companyName().trim() : businessName;
        Company company = companyService.createInternal(tenant.getId(), org.getId(),
                new CreateCompanyRequest(companyName, companyName, null, null, request.gstin(), null));

        subscriptionService.assertCanAddStores(tenant.getId(), 1);
        String storeName = StringUtils.hasText(request.storeName()) ? request.storeName().trim() : "Main Store";
        storeService.createInternal(company, new StoreDetails(storeName, null, "RETAIL", null,
                request.drugLicenseNumber(), request.mobile(), null, null, null, request.storeCity(), null,
                request.storeStateCode(), request.storePincode(), false));

        auditService.record(AuditEvent.builder().tenantId(tenant.getId()).organizationId(org.getId())
                .actorUserId(user.getId()).category(AuditCategory.AUTH).action("OWNER_REGISTERED")
                .entityType("user").entityId(user.getId()).build());
        notificationService.notifyFromTemplate(user.getId(), tenant.getId(), org.getId(), "WELCOME",
                Map.of("organizationName", org.getName()), "/onboarding");
        return user;
    }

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

    private String tenantCode(String name) {
        String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (slug.length() > 40) {
            slug = slug.substring(0, 40);
        }
        if (slug.isEmpty()) {
            slug = "tenant";
        }
        String code;
        do {
            byte[] bytes = new byte[3];
            RANDOM.nextBytes(bytes);
            code = slug + "-" + HexFormat.of().formatHex(bytes);
        } while (tenantRepository.existsByCode(code));
        return code;
    }
}
