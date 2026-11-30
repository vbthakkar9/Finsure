package com.finsure.organization;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.validation.IndianTaxIds;
import com.finsure.organization.dto.OrganizationDtos.GstRegistrationDto;
import com.finsure.organization.dto.OrganizationDtos.GstRegistrationRequest;
import com.finsure.organization.dto.OrganizationDtos.ModuleDto;
import com.finsure.organization.dto.OrganizationDtos.OrganizationDto;
import com.finsure.organization.dto.OrganizationDtos.UpdateOrganizationRequest;
import com.finsure.organization.entity.Organization;
import com.finsure.organization.entity.OrganizationGstRegistration;
import com.finsure.organization.entity.OrganizationModule;
import com.finsure.organization.repository.OrganizationGstRegistrationRepository;
import com.finsure.organization.repository.OrganizationModuleRepository;
import com.finsure.organization.repository.OrganizationRepository;
import com.finsure.role.RoleAssignmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The organization (the business, one per tenant): profile, legal identity, GST registrations
 * and module enablement. Authorization is checked by the controller on the organization id.
 */
@Service
@RequiredArgsConstructor
public class OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final OrganizationGstRegistrationRepository gstRepository;
    private final OrganizationModuleRepository moduleRepository;
    private final RoleAssignmentService roleAssignmentService;
    private final AuditService auditService;
    private final JdbcTemplate jdbc;
    private final ModuleService moduleService;
    private final org.springframework.context.ApplicationEventPublisher eventPublisher;

    /**
     * Creates the tenant's organization with its owner membership, OWNER role and module
     * entitlements. No authorization or limit checks. Callers must perform them.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Organization createInternal(UUID tenantId, String name, String legalName, UUID ownerUserId,
                                       List<String> moduleCodes) {
        Organization org = new Organization();
        org.setTenantId(tenantId);
        org.setName(name.trim());
        org.setLegalName(StringUtils.hasText(legalName) ? legalName.trim() : name.trim());
        org.setOwnerUserId(ownerUserId);
        org = organizationRepository.saveAndFlush(org);

        for (String module : moduleCodes) {
            OrganizationModule m = new OrganizationModule();
            m.setTenantId(tenantId);
            m.setOrganizationId(org.getId());
            m.setModuleCode(module);
            m.setEnabled(true);
            m.setEnabledAt(Instant.now());
            moduleRepository.save(m);
        }
        moduleRepository.flush();

        eventPublisher.publishEvent(new OrganizationCreatedEvent(tenantId, org.getId()));

        roleAssignmentService.addOrganizationMember(tenantId, org.getId(), ownerUserId, true, ownerUserId);
        roleAssignmentService.assignOrganizationRole(tenantId, org.getId(), ownerUserId, "OWNER", ownerUserId);
        auditService.record(AuditEvent.builder().tenantId(tenantId).organizationId(org.getId()).actorUserId(ownerUserId)
                .category(AuditCategory.DATA).action("ORGANIZATION_CREATED").entityType("organization")
                .entityId(org.getId()).details(Map.of("name", org.getName())).build());
        return org;
    }

    @Transactional(readOnly = true)
    public OrganizationDto get(UUID orgId) {
        return toDto(load(orgId));
    }

    @Transactional
    public OrganizationDto update(UUID orgId, UpdateOrganizationRequest request) {
        Organization org = load(orgId);
        if (!org.getVersion().equals(request.version())) {
            throw new ObjectOptimisticLockingFailureException(Organization.class, orgId);
        }
        OrganizationDto before = toDto(org);
        String pan = StringUtils.hasText(request.pan()) ? IndianTaxIds.normalize(request.pan()) : null;
        if (pan != null) {
            for (OrganizationGstRegistration reg : gstRepository.findByOrganizationIdOrderByStateCodeAscGstinAsc(orgId)) {
                if (!pan.equals(IndianTaxIds.panOf(reg.getGstin()))) {
                    throw BusinessException.badRequest("PAN_GSTIN_MISMATCH",
                            "The PAN does not match the GST registration " + reg.getGstin());
                }
            }
        }
        org.setName(request.name().trim());
        org.setLegalName(trim(request.legalName()));
        org.setPan(pan);
        org.setBusinessType(request.businessType());
        org.setEmail(trim(request.email()));
        org.setPhone(trim(request.phone()));
        org.setWebsite(trim(request.website()));
        org.setAddressLine1(trim(request.addressLine1()));
        org.setAddressLine2(trim(request.addressLine2()));
        org.setCity(trim(request.city()));
        org.setStateCode(trim(request.stateCode()));
        org.setPincode(trim(request.pincode()));
        org.setInvoiceTerms(trim(request.invoiceTerms()));
        org = organizationRepository.saveAndFlush(org);

        OrganizationDto after = toDto(org);
        auditService.record(AuditEvent.builder().tenantId(org.getTenantId()).organizationId(orgId)
                .category(AuditCategory.DATA).action("ORGANIZATION_UPDATED").entityType("organization").entityId(orgId)
                .before(before).after(after).build());
        return after;
    }

    @Transactional(readOnly = true)
    public List<ModuleDto> modules(UUID orgId) {
        return moduleService.modules(orgId);
    }

    // ------------------------------------------------------------------ GST registrations

    @Transactional(readOnly = true)
    public List<GstRegistrationDto> gstRegistrations(UUID orgId) {
        load(orgId);
        return gstRepository.findByOrganizationIdOrderByStateCodeAscGstinAsc(orgId).stream().map(this::toDto).toList();
    }

    @Transactional
    public GstRegistrationDto addGstRegistration(UUID orgId, GstRegistrationRequest request) {
        return toDto(addGstRegistrationInternal(load(orgId), request));
    }

    /**
     * Adds a GST registration. The GSTIN must be valid, carry the organization's PAN (the PAN is
     * taken from the first GSTIN when not set yet) and be the only active registration for its state.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OrganizationGstRegistration addGstRegistrationInternal(Organization org, GstRegistrationRequest request) {
        String gstin = IndianTaxIds.normalize(request.gstin());
        if (!IndianTaxIds.isValidGstin(gstin)) {
            throw BusinessException.badRequest("INVALID_GSTIN", "GSTIN " + gstin + " is not valid");
        }
        String pan = IndianTaxIds.panOf(gstin);
        if (org.getPan() != null && !org.getPan().equals(pan)) {
            throw BusinessException.badRequest("PAN_GSTIN_MISMATCH", "The GSTIN does not belong to the organization's PAN");
        }
        if (gstRepository.existsByGstin(gstin)) {
            throw BusinessException.conflict("GSTIN_EXISTS", "This GSTIN is already registered");
        }
        String state = IndianTaxIds.stateCodeOf(gstin);
        if (gstRepository.existsByOrganizationIdAndStateCodeAndStatus(org.getId(), state, "ACTIVE")) {
            throw BusinessException.conflict("GST_STATE_EXISTS",
                    "The organization already has a GST registration for state " + state);
        }
        if (org.getPan() == null) {
            org.setPan(pan);
            organizationRepository.saveAndFlush(org);
        }
        boolean primary = request.primary() || !gstRepository.existsByOrganizationIdAndPrimaryTrue(org.getId());
        if (primary) {
            clearPrimary(org.getId());
        }
        OrganizationGstRegistration reg = new OrganizationGstRegistration();
        reg.setTenantId(org.getTenantId());
        reg.setOrganizationId(org.getId());
        reg.setGstin(gstin);
        reg.setStateCode(state);
        reg.setLegalName(StringUtils.hasText(request.legalName()) ? request.legalName().trim() : org.getLegalName());
        reg.setTradeName(StringUtils.hasText(request.tradeName()) ? request.tradeName().trim() : org.getName());
        reg.setRegistrationType(request.registrationType() != null ? request.registrationType() : "REGULAR");
        reg.setEffectiveFrom(request.effectiveFrom());
        reg.setPrimary(primary);
        reg = gstRepository.saveAndFlush(reg);
        auditService.record(AuditEvent.builder().tenantId(org.getTenantId()).organizationId(org.getId())
                .category(AuditCategory.DATA).action("GST_REGISTRATION_ADDED").entityType("organization_gst_registration")
                .entityId(reg.getId()).details(Map.of("gstin", gstin)).build());
        return reg;
    }

    @Transactional
    public GstRegistrationDto makePrimary(UUID orgId, UUID registrationId) {
        Organization org = load(orgId);
        OrganizationGstRegistration reg = gstRepository.findByIdAndOrganizationId(registrationId, orgId)
                .orElseThrow(() -> BusinessException.notFound("GST registration"));
        if (!reg.isPrimary()) {
            clearPrimary(orgId);
            reg.setPrimary(true);
            reg = gstRepository.saveAndFlush(reg);
            auditService.record(AuditEvent.builder().tenantId(org.getTenantId()).organizationId(orgId)
                    .category(AuditCategory.DATA).action("GST_REGISTRATION_PRIMARY").entityType("organization_gst_registration")
                    .entityId(registrationId).details(Map.of("gstin", reg.getGstin())).build());
        }
        return toDto(reg);
    }

    private void clearPrimary(UUID orgId) {
        gstRepository.findByOrganizationIdOrderByStateCodeAscGstinAsc(orgId).stream()
                .filter(OrganizationGstRegistration::isPrimary)
                .forEach(r -> {
                    r.setPrimary(false);
                    gstRepository.saveAndFlush(r);
                });
    }

    // ------------------------------------------------------------------ helpers

    private Organization load(UUID orgId) {
        return organizationRepository.findById(orgId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, orgId));
    }

    private GstRegistrationDto toDto(OrganizationGstRegistration r) {
        Long stores = jdbc.queryForObject("SELECT count(*) FROM stores WHERE gst_registration_id = ?", Long.class, r.getId());
        return new GstRegistrationDto(r.getId(), r.getGstin(), r.getStateCode(), r.getLegalName(), r.getTradeName(),
                r.getRegistrationType(), r.getEffectiveFrom(), r.getEffectiveTo(), r.isPrimary(), r.getStatus(),
                stores == null ? 0 : stores);
    }

    private static OrganizationDto toDto(Organization o) {
        return new OrganizationDto(o.getId(), o.getName(), o.getLegalName(), o.getPan(), o.getBusinessType(), o.getStatus(),
                o.getOwnerUserId(), o.getVersion(), o.getCreatedAt(), o.getEmail(), o.getPhone(), o.getWebsite(),
                o.getAddressLine1(), o.getAddressLine2(), o.getCity(), o.getStateCode(), o.getPincode(), o.getInvoiceTerms());
    }

    private static String trim(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
