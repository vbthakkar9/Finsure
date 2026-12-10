package com.finsure.organization;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.validation.IndianTaxIds;
import com.finsure.organization.dto.OrganizationDtos.ModuleDto;
import com.finsure.organization.dto.OrganizationDtos.OrganizationDto;
import com.finsure.organization.dto.OrganizationDtos.UpdateOrganizationRequest;
import com.finsure.organization.entity.Organization;
import com.finsure.organization.entity.OrganizationModule;
import com.finsure.organization.repository.OrganizationModuleRepository;
import com.finsure.organization.repository.OrganizationRepository;
import com.finsure.role.RoleAssignmentService;
import lombok.RequiredArgsConstructor;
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
 * The organization (the business, one per tenant): profile, legal identity and module
 * enablement. GSTINs belong to stores. Authorization is checked by the controller on the organization id.
 */
@Service
@RequiredArgsConstructor
public class OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final OrganizationModuleRepository moduleRepository;
    private final RoleAssignmentService roleAssignmentService;
    private final AuditService auditService;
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

    // ------------------------------------------------------------------ helpers

    private Organization load(UUID orgId) {
        return organizationRepository.findById(orgId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, orgId));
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
