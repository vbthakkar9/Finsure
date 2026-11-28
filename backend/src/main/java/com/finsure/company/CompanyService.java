package com.finsure.company;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.validation.IndianTaxIds;
import com.finsure.company.dto.CompanyDtos.CompanyDto;
import com.finsure.company.dto.CompanyDtos.CreateCompanyRequest;
import com.finsure.company.dto.CompanyDtos.GstRegistrationDto;
import com.finsure.company.dto.CompanyDtos.GstRegistrationRequest;
import com.finsure.company.dto.CompanyDtos.UpdateCompanyRequest;
import com.finsure.company.entity.Company;
import com.finsure.company.entity.CompanyGstRegistration;
import com.finsure.company.entity.CompanySettings;
import com.finsure.company.mapper.CompanyMapper;
import com.finsure.company.repository.CompanyGstRegistrationRepository;
import com.finsure.company.repository.CompanyRepository;
import com.finsure.company.repository.CompanySettingsRepository;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CompanyService {

    private final CompanyRepository companyRepository;
    private final CompanyGstRegistrationRepository gstRepository;
    private final CompanySettingsRepository settingsRepository;
    private final CompanyMapper mapper;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final SubscriptionService subscriptionService;
    private final AuditService auditService;

    /** Companies of the selected organization the user can fully access. */
    @Transactional(readOnly = true)
    public List<CompanyDto> listAccessible() {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        Set<UUID> allowed = authorizationService.fullyAccessibleCompanyIds(ctx);
        return companyRepository.findByOrganizationIdOrderByName(ctx.organizationId()).stream()
                .filter(c -> allowed.contains(c.getId()))
                .map(mapper::toDto)
                .toList();
    }

    /** Creates a company in the selected organization (requires organization-level COMPANY_MANAGE). */
    @Transactional
    public CompanyDto create(CreateCompanyRequest request) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "COMPANY_MANAGE");
        subscriptionService.assertCanAddCompanies(ctx.tenantId(), 1);
        return mapper.toDto(createInternal(ctx.tenantId(), ctx.organizationId(), request));
    }

    /**
     * Creates a company without authorization checks. Callers (registration, onboarding, create)
     * must have authorized the operation and checked plan limits.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Company createInternal(UUID tenantId, UUID orgId, CreateCompanyRequest request) {
        String name = request.name().trim();
        if (companyRepository.existsByOrganizationIdAndNameIgnoreCase(orgId, name)) {
            throw BusinessException.conflict("COMPANY_EXISTS", "A company named '" + name + "' already exists");
        }
        String gstin = IndianTaxIds.normalize(request.gstin());
        String pan = StringUtils.hasText(request.pan()) ? IndianTaxIds.normalize(request.pan()) : null;
        if (StringUtils.hasText(gstin)) {
            validateGstin(gstin);
            if (pan == null) {
                pan = IndianTaxIds.panOf(gstin);
            } else if (!pan.equals(IndianTaxIds.panOf(gstin))) {
                throw BusinessException.badRequest("PAN_GSTIN_MISMATCH", "The GSTIN does not belong to the given PAN");
            }
        }

        Company company = new Company();
        company.setTenantId(tenantId);
        company.setOrganizationId(orgId);
        company.setName(name);
        company.setLegalName(StringUtils.hasText(request.legalName()) ? request.legalName().trim() : name);
        company.setPan(pan);
        company.setBusinessType(request.businessType() != null ? request.businessType() : "PROPRIETORSHIP");
        company = companyRepository.saveAndFlush(company);

        CompanySettings settings = new CompanySettings();
        settings.setTenantId(tenantId);
        settings.setCompanyId(company.getId());
        settingsRepository.save(settings);

        if (StringUtils.hasText(gstin)) {
            addGstRegistrationInternal(company, new GstRegistrationRequest(gstin, company.getLegalName(), name,
                    request.registrationType(), null, true));
        }
        auditService.record(AuditEvent.builder().tenantId(tenantId).organizationId(orgId).companyId(company.getId())
                .category(AuditCategory.DATA).action("COMPANY_CREATED").entityType("company").entityId(company.getId())
                .after(mapper.toDto(company)).build());
        return company;
    }

    @Transactional(readOnly = true)
    public CompanyDto get(UUID companyId) {
        return mapper.toDto(load(companyId));
    }

    @Transactional
    public CompanyDto update(UUID companyId, UpdateCompanyRequest request) {
        Company company = load(companyId);
        if (!company.getVersion().equals(request.version())) {
            throw new ObjectOptimisticLockingFailureException(Company.class, companyId);
        }
        CompanyDto before = mapper.toDto(company);
        String name = request.name().trim();
        if (!name.equalsIgnoreCase(company.getName())
                && companyRepository.existsByOrganizationIdAndNameIgnoreCase(company.getOrganizationId(), name)) {
            throw BusinessException.conflict("COMPANY_EXISTS", "A company named '" + name + "' already exists");
        }
        company.setName(name);
        company.setLegalName(request.legalName());
        company.setPan(StringUtils.hasText(request.pan()) ? IndianTaxIds.normalize(request.pan()) : null);
        company.setBusinessType(request.businessType());
        company.setStatus(request.status());
        company = companyRepository.saveAndFlush(company);
        auditService.record(AuditEvent.builder().tenantId(company.getTenantId()).organizationId(company.getOrganizationId())
                .companyId(companyId).category(AuditCategory.DATA).action("COMPANY_UPDATED").entityType("company")
                .entityId(companyId).before(before).after(mapper.toDto(company)).build());
        return mapper.toDto(company);
    }

    @Transactional(readOnly = true)
    public List<GstRegistrationDto> gstRegistrations(UUID companyId) {
        load(companyId);
        return gstRepository.findByCompanyIdOrderByGstin(companyId).stream().map(mapper::toDto).toList();
    }

    @Transactional
    public GstRegistrationDto addGstRegistration(UUID companyId, GstRegistrationRequest request) {
        Company company = load(companyId);
        return mapper.toDto(addGstRegistrationInternal(company, request));
    }

    private CompanyGstRegistration addGstRegistrationInternal(Company company, GstRegistrationRequest request) {
        String gstin = IndianTaxIds.normalize(request.gstin());
        validateGstin(gstin);
        if (company.getPan() != null && !company.getPan().equals(IndianTaxIds.panOf(gstin))) {
            throw BusinessException.badRequest("PAN_GSTIN_MISMATCH", "The GSTIN does not belong to this company's PAN");
        }
        if (gstRepository.existsByTenantIdAndGstin(company.getTenantId(), gstin)) {
            throw BusinessException.conflict("GSTIN_EXISTS", "This GSTIN is already registered");
        }
        boolean primary = request.primary() || !gstRepository.existsByCompanyIdAndPrimaryTrue(company.getId());
        if (primary) {
            gstRepository.findByCompanyIdOrderByGstin(company.getId()).stream()
                    .filter(CompanyGstRegistration::isPrimary)
                    .forEach(r -> {
                        r.setPrimary(false);
                        gstRepository.saveAndFlush(r);
                    });
        }
        CompanyGstRegistration reg = new CompanyGstRegistration();
        reg.setTenantId(company.getTenantId());
        reg.setCompanyId(company.getId());
        reg.setGstin(gstin);
        reg.setStateCode(IndianTaxIds.stateCodeOf(gstin));
        reg.setLegalName(request.legalName());
        reg.setTradeName(request.tradeName());
        reg.setRegistrationType(request.registrationType() != null ? request.registrationType() : "REGULAR");
        reg.setEffectiveFrom(request.effectiveFrom());
        reg.setPrimary(primary);
        reg = gstRepository.saveAndFlush(reg);
        auditService.record(AuditEvent.builder().tenantId(company.getTenantId()).organizationId(company.getOrganizationId())
                .companyId(company.getId()).category(AuditCategory.DATA).action("GST_REGISTRATION_ADDED")
                .entityType("company_gst_registration").entityId(reg.getId())
                .details(Map.of("gstin", gstin)).build());
        return reg;
    }

    /** Loads a company. Callers have authorized access via @PreAuthorize on the company id. */
    private Company load(UUID companyId) {
        return companyRepository.findById(companyId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.COMPANY, companyId));
    }

    private static void validateGstin(String gstin) {
        if (!IndianTaxIds.isValidGstin(gstin)) {
            throw BusinessException.badRequest("INVALID_GSTIN", "GSTIN " + gstin + " is not valid");
        }
    }
}
