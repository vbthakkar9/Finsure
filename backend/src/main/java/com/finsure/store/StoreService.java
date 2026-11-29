package com.finsure.store;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.sequence.NumberSequenceService;
import com.finsure.organization.entity.OrganizationGstRegistration;
import com.finsure.organization.repository.OrganizationGstRegistrationRepository;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.store.dto.StoreDtos.StoreDetails;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsRequest;
import com.finsure.store.dto.StoreDtos.UpdateStoreRequest;
import com.finsure.store.entity.Store;
import com.finsure.store.entity.StoreSettings;
import com.finsure.store.mapper.StoreMapper;
import com.finsure.store.repository.StoreRepository;
import com.finsure.store.repository.StoreSettingsRepository;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Stores of the organization. A store uses the organization's GST registration of its state:
 * an explicitly chosen registration must belong to the organization and match the store's state.
 */
@Service
@RequiredArgsConstructor
public class StoreService {

    private final StoreRepository storeRepository;
    private final StoreSettingsRepository storeSettingsRepository;
    private final OrganizationGstRegistrationRepository gstRepository;
    private final StoreMapper mapper;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final SubscriptionService subscriptionService;
    private final NumberSequenceService sequenceService;
    private final AuditService auditService;

    /** Stores in the selected organization that the user can access. */
    @Transactional(readOnly = true)
    public List<StoreDto> listAccessible() {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        Set<UUID> allowed = authorizationService.accessibleStoreIds(ctx);
        List<Store> stores = storeRepository.findByOrganizationIdOrderByName(ctx.organizationId()).stream()
                .filter(s -> allowed.contains(s.getId()))
                .toList();
        return toDtos(stores);
    }

    /** Creates a store in the selected organization. Requires organization-level STORE_MANAGE. */
    @Transactional
    public StoreDto create(StoreDetails details) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "STORE_MANAGE");
        subscriptionService.assertCanAddStores(ctx.tenantId(), 1);
        return toDto(createInternal(ctx.tenantId(), ctx.organizationId(), details));
    }

    /** Creates a store without authorization or limit checks. The caller must have done both. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Store createInternal(UUID tenantId, UUID orgId, StoreDetails details) {
        Store store = new Store();
        store.setTenantId(tenantId);
        store.setOrganizationId(orgId);
        store.setCode(resolveCode(tenantId, orgId, details.code()));
        apply(store, details);
        store = storeRepository.saveAndFlush(store);

        StoreSettings settings = new StoreSettings();
        settings.setTenantId(store.getTenantId());
        settings.setStoreId(store.getId());
        storeSettingsRepository.save(settings);

        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .storeId(store.getId()).category(AuditCategory.DATA)
                .action("STORE_CREATED").entityType("store").entityId(store.getId())
                .details(Map.of("code", store.getCode(), "name", store.getName())).build());
        return store;
    }

    @Transactional(readOnly = true)
    public StoreDto get(UUID storeId) {
        return toDto(load(storeId));
    }

    /** Updates a store. Requires STORE_MANAGE on the store (checked by the controller). */
    @Transactional
    public StoreDto update(UUID storeId, UpdateStoreRequest request) {
        Store store = load(storeId);
        if (!store.getVersion().equals(request.version())) {
            throw new ObjectOptimisticLockingFailureException(Store.class, storeId);
        }
        StoreDetails details = request.store();
        StoreDto before = toDto(store);
        if (StringUtils.hasText(details.code()) && !details.code().equalsIgnoreCase(store.getCode())) {
            store.setCode(resolveCode(store.getTenantId(), store.getOrganizationId(), details.code()));
        }
        apply(store, details);
        if ("ACTIVE".equals(request.status()) && !"ACTIVE".equals(store.getStatus())) {
            subscriptionService.assertCanAddStores(store.getTenantId(), 1);
        }
        store.setStatus(request.status());
        store = storeRepository.saveAndFlush(store);
        StoreDto after = toDto(store);
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .storeId(storeId).category(AuditCategory.DATA).action("STORE_UPDATED")
                .entityType("store").entityId(storeId).before(before).after(after).build());
        return after;
    }

    // ------------------------------------------------------------ receipt profile

    @Transactional
    public StoreSettingsDto settings(UUID storeId) {
        return toSettingsDto(loadSettings(load(storeId)));
    }

    @Transactional
    public StoreSettingsDto updateSettings(UUID storeId, StoreSettingsRequest request) {
        Store store = load(storeId);
        StoreSettings s = loadSettings(store);
        if (!s.getVersion().equals(request.version())) {
            throw new ObjectOptimisticLockingFailureException(StoreSettings.class, s.getId());
        }
        StoreSettingsDto before = toSettingsDto(s);
        s.setReceiptHeader(blankToNull(request.receiptHeader()));
        s.setReceiptFooter(blankToNull(request.receiptFooter()));
        s.setPharmacistName(blankToNull(request.pharmacistName()));
        s.setPharmacistRegistrationNumber(blankToNull(request.pharmacistRegistrationNumber()));
        StoreSettingsDto after = toSettingsDto(storeSettingsRepository.saveAndFlush(s));
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .storeId(storeId).category(AuditCategory.CONFIGURATION)
                .action("STORE_SETTINGS_UPDATED").entityType("store_settings").entityId(s.getId())
                .before(before).after(after).build());
        return after;
    }

    /** Stores created before settings existed get their row on first access. */
    private StoreSettings loadSettings(Store store) {
        return storeSettingsRepository.findByStoreId(store.getId()).orElseGet(() -> {
            StoreSettings s = new StoreSettings();
            s.setTenantId(store.getTenantId());
            s.setStoreId(store.getId());
            return storeSettingsRepository.saveAndFlush(s);
        });
    }

    private static StoreSettingsDto toSettingsDto(StoreSettings s) {
        return new StoreSettingsDto(s.getStoreId(), s.getReceiptHeader(), s.getReceiptFooter(), s.getPharmacistName(),
                s.getPharmacistRegistrationNumber(), s.getVersion());
    }

    // ------------------------------------------------------------ helpers

    private void apply(Store store, StoreDetails d) {
        store.setName(d.name().trim());
        store.setStoreType(d.storeType() != null ? d.storeType() : "RETAIL");
        store.setDrugLicenseNumber(blankToNull(d.drugLicenseNumber()));
        store.setPhone(blankToNull(d.phone()));
        store.setEmail(blankToNull(d.email()));
        store.setAddressLine1(blankToNull(d.addressLine1()));
        store.setAddressLine2(blankToNull(d.addressLine2()));
        store.setCity(blankToNull(d.city()));
        store.setDistrict(blankToNull(d.district()));
        store.setPincode(blankToNull(d.pincode()));

        String stateCode = blankToNull(d.stateCode());
        OrganizationGstRegistration reg = resolveGstRegistration(store.getOrganizationId(), d.gstRegistrationId(), stateCode);
        store.setGstRegistrationId(reg != null ? reg.getId() : null);
        store.setStateCode(reg != null ? reg.getStateCode() : stateCode);
    }

    /**
     * An explicit registration must belong to the organization and match the store's state.
     * Otherwise the organization's active registration of the store's state is used; a store
     * without a state takes the primary registration (and its state). None is fine: the store
     * then sells without a GSTIN (e.g. a state where the business is not yet registered).
     */
    private OrganizationGstRegistration resolveGstRegistration(UUID orgId, UUID requestedId, String stateCode) {
        List<OrganizationGstRegistration> active = gstRepository.findByOrganizationIdOrderByStateCodeAscGstinAsc(orgId)
                .stream().filter(r -> "ACTIVE".equals(r.getStatus())).toList();
        if (requestedId != null) {
            OrganizationGstRegistration reg = gstRepository.findByIdAndOrganizationId(requestedId, orgId)
                    .orElseThrow(() -> BusinessException.badRequest("INVALID_GST_REGISTRATION",
                            "The GST registration does not belong to this organization"));
            if (stateCode != null && !stateCode.equals(reg.getStateCode())) {
                throw BusinessException.badRequest("STATE_GSTIN_MISMATCH",
                        "The store's state must match the state of its GST registration (" + reg.getStateCode() + ")");
            }
            return reg;
        }
        if (stateCode != null) {
            return active.stream().filter(r -> stateCode.equals(r.getStateCode())).findFirst().orElse(null);
        }
        return active.stream().filter(OrganizationGstRegistration::isPrimary).findFirst().orElse(null);
    }

    private String resolveCode(UUID tenantId, UUID orgId, String requested) {
        if (StringUtils.hasText(requested)) {
            String code = requested.trim().toUpperCase(Locale.ROOT);
            if (storeRepository.existsByOrganizationIdAndCodeIgnoreCase(orgId, code)) {
                throw BusinessException.conflict("STORE_CODE_EXISTS", "Store code " + code + " is already used");
            }
            return code;
        }
        String code;
        do {
            code = sequenceService.next(tenantId, "STORE_CODE", "ORGANIZATION", orgId, "ALL", "ST", 3);
        } while (storeRepository.existsByOrganizationIdAndCodeIgnoreCase(orgId, code));
        return code;
    }

    private Store load(UUID storeId) {
        return storeRepository.findById(storeId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, storeId));
    }

    private StoreDto toDto(Store store) {
        return toDtos(List.of(store)).get(0);
    }

    private List<StoreDto> toDtos(List<Store> stores) {
        Map<UUID, String> gstins = gstRepository.findAllById(stores.stream().map(Store::getGstRegistrationId)
                        .filter(Objects::nonNull).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(OrganizationGstRegistration::getId, OrganizationGstRegistration::getGstin));
        return stores.stream()
                .map(s -> mapper.toDto(s, s.getGstRegistrationId() == null ? null : gstins.get(s.getGstRegistrationId())))
                .toList();
    }

    private static String blankToNull(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
