package com.finsure.organization;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.organization.dto.OrganizationDtos.CreateOrganizationRequest;
import com.finsure.organization.dto.OrganizationDtos.ModuleDto;
import com.finsure.organization.dto.OrganizationDtos.OrganizationDto;
import com.finsure.organization.dto.OrganizationDtos.UpdateOrganizationRequest;
import com.finsure.organization.entity.Organization;
import com.finsure.organization.entity.OrganizationModule;
import com.finsure.organization.entity.OrganizationSettings;
import com.finsure.organization.repository.OrganizationModuleRepository;
import com.finsure.organization.repository.OrganizationRepository;
import com.finsure.organization.repository.OrganizationSettingsRepository;
import com.finsure.role.RoleAssignmentService;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final OrganizationSettingsRepository settingsRepository;
    private final OrganizationModuleRepository moduleRepository;
    private final RoleAssignmentService roleAssignmentService;
    private final SubscriptionService subscriptionService;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final AuditService auditService;
    private final JdbcTemplate jdbc;

    /**
     * Creates an organization with its owner membership, OWNER role, profile and module
     * entitlements. No authorization or limit checks. Callers must perform them.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Organization createInternal(UUID tenantId, String name, UUID ownerUserId, List<String> moduleCodes) {
        Organization org = new Organization();
        org.setTenantId(tenantId);
        org.setName(name.trim());
        org.setOwnerUserId(ownerUserId);
        org = organizationRepository.saveAndFlush(org);

        OrganizationSettings settings = new OrganizationSettings();
        settings.setTenantId(tenantId);
        settings.setOrganizationId(org.getId());
        settings.setDisplayName(org.getName());
        settingsRepository.save(settings);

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

        roleAssignmentService.addOrganizationMember(tenantId, org.getId(), ownerUserId, true, ownerUserId);
        roleAssignmentService.assignOrganizationRole(tenantId, org.getId(), ownerUserId, "OWNER", ownerUserId);
        auditService.record(AuditEvent.builder().tenantId(tenantId).organizationId(org.getId()).actorUserId(ownerUserId)
                .category(AuditCategory.DATA).action("ORGANIZATION_CREATED").entityType("organization")
                .entityId(org.getId()).details(java.util.Map.of("name", org.getName())).build());
        return org;
    }

    /** Creates another organization in the tenant of the selected organization. */
    @Transactional
    public OrganizationDto create(CreateOrganizationRequest request) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "ORG_MANAGE");
        subscriptionService.assertCanAddOrganization(ctx.tenantId());
        List<String> modules = jdbc.queryForList("""
                        SELECT module_code FROM organization_modules WHERE organization_id = ? AND enabled ORDER BY module_code""",
                String.class, ctx.organizationId());
        Organization org = createInternal(ctx.tenantId(), request.name(), ctx.userId(), modules);
        return toDto(org);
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
        org.setName(request.name().trim());
        organizationRepository.saveAndFlush(org);

        OrganizationSettings s = settingsRepository.findByOrganizationId(orgId).orElseGet(() -> {
            OrganizationSettings n = new OrganizationSettings();
            n.setTenantId(org.getTenantId());
            n.setOrganizationId(orgId);
            return n;
        });
        s.setDisplayName(trim(request.displayName()));
        s.setEmail(trim(request.email()));
        s.setPhone(trim(request.phone()));
        s.setWebsite(trim(request.website()));
        s.setAddressLine1(trim(request.addressLine1()));
        s.setAddressLine2(trim(request.addressLine2()));
        s.setCity(trim(request.city()));
        s.setStateCode(trim(request.stateCode()));
        s.setPincode(trim(request.pincode()));
        settingsRepository.saveAndFlush(s);

        OrganizationDto after = toDto(org);
        auditService.record(AuditEvent.builder().tenantId(org.getTenantId()).organizationId(orgId)
                .category(AuditCategory.DATA).action("ORGANIZATION_UPDATED").entityType("organization").entityId(orgId)
                .before(before).after(after).build());
        return after;
    }

    @Transactional(readOnly = true)
    public List<ModuleDto> modules(UUID orgId) {
        return jdbc.query("""
                        SELECT md.code, md.name, md.is_available, md.is_core, COALESCE(om.enabled, FALSE) OR md.is_core AS enabled
                        FROM module_definitions md
                        LEFT JOIN organization_modules om ON om.module_code = md.code AND om.organization_id = ?
                        ORDER BY md.display_order""",
                (rs, i) -> new ModuleDto(rs.getString("code"), rs.getString("name"), rs.getBoolean("enabled"),
                        rs.getBoolean("is_available"), rs.getBoolean("is_core")), orgId);
    }

    private Organization load(UUID orgId) {
        return organizationRepository.findById(orgId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, orgId));
    }

    private OrganizationDto toDto(Organization o) {
        OrganizationSettings s = settingsRepository.findByOrganizationId(o.getId()).orElse(new OrganizationSettings());
        return new OrganizationDto(o.getId(), o.getName(), o.getStatus(), o.getOwnerUserId(), o.getVersion(),
                o.getCreatedAt(), s.getDisplayName(), s.getEmail(), s.getPhone(), s.getWebsite(), s.getAddressLine1(),
                s.getAddressLine2(), s.getCity(), s.getStateCode(), s.getPincode());
    }

    private static String trim(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
