package com.finsure.store;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.branch.Branch;
import com.finsure.branch.BranchRepository;
import com.finsure.common.exception.BusinessException;
import com.finsure.company.entity.Company;
import com.finsure.company.entity.CompanyGstRegistration;
import com.finsure.company.repository.CompanyGstRegistrationRepository;
import com.finsure.company.repository.CompanyRepository;
import com.finsure.configuration.sequence.NumberSequenceService;
import com.finsure.organization.ModuleAccess;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.store.dto.StoreDtos.BranchDto;
import com.finsure.store.dto.StoreDtos.BranchRequest;
import com.finsure.store.dto.StoreDtos.CreateStoreRequest;
import com.finsure.store.dto.StoreDtos.StoreDetails;
import com.finsure.store.dto.StoreDtos.StoreDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsDto;
import com.finsure.store.dto.StoreDtos.StoreSettingsRequest;
import com.finsure.store.dto.StoreDtos.UpdateStoreRequest;
import com.finsure.store.dto.StoreDtos.WarehouseDto;
import com.finsure.store.dto.StoreDtos.WarehouseRequest;
import com.finsure.store.entity.Store;
import com.finsure.store.entity.StoreSettings;
import com.finsure.store.mapper.StoreMapper;
import com.finsure.store.repository.StoreRepository;
import com.finsure.store.repository.StoreSettingsRepository;
import com.finsure.subscription.SubscriptionService;
import com.finsure.warehouse.Warehouse;
import com.finsure.warehouse.WarehouseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StoreService {

    private static final String DEFAULT_WAREHOUSE_CODE = "MAIN";

    private final StoreRepository storeRepository;
    private final StoreSettingsRepository storeSettingsRepository;
    private final CompanyRepository companyRepository;
    private final CompanyGstRegistrationRepository gstRepository;
    private final WarehouseRepository warehouseRepository;
    private final BranchRepository branchRepository;
    private final StoreMapper mapper;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final SubscriptionService subscriptionService;
    private final NumberSequenceService sequenceService;
    private final AuditService auditService;
    private final ModuleAccess moduleAccess;

    /** Stores in the selected organization that the user can access, optionally for one company. */
    @Transactional(readOnly = true)
    public List<StoreDto> listAccessible(UUID companyId) {
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        Set<UUID> allowed = authorizationService.accessibleStoreIds(ctx);
        List<Store> stores = storeRepository.findByOrganizationIdOrderByName(ctx.organizationId()).stream()
                .filter(s -> allowed.contains(s.getId()))
                .filter(s -> companyId == null || companyId.equals(s.getCompanyId()))
                .toList();
        return toDtos(stores);
    }

    /** Creates a store. Requires STORE_MANAGE on the target company. */
    @Transactional
    public StoreDto create(CreateStoreRequest request) {
        AuthorizedContext orgCtx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        Company company = companyRepository.findByIdAndOrganizationId(request.companyId(), orgCtx.organizationId())
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.COMPANY, request.companyId()));
        AuthorizedContext companyCtx = new AuthorizedContext(orgCtx.userId(), orgCtx.tenantId(), orgCtx.organizationId(),
                company.getId(), null);
        authorizationService.require(companyCtx, "STORE_MANAGE");
        subscriptionService.assertCanAddStores(orgCtx.tenantId(), 1);
        return toDto(createInternal(company, request.store()));
    }

    /** Creates a store without authorization or limit checks. The caller must have done both. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Store createInternal(Company company, StoreDetails details) {
        Store store = new Store();
        store.setTenantId(company.getTenantId());
        store.setOrganizationId(company.getOrganizationId());
        store.setCompanyId(company.getId());
        store.setCode(resolveCode(company, details.code()));
        apply(store, company, details);
        if (details.warehouseEnabled()) {
            requireWarehouses(company.getOrganizationId());
        }
        store.setWarehouseEnabled(details.warehouseEnabled());
        store = storeRepository.saveAndFlush(store);

        StoreSettings settings = new StoreSettings();
        settings.setTenantId(store.getTenantId());
        settings.setStoreId(store.getId());
        storeSettingsRepository.save(settings);

        if (store.isWarehouseEnabled()) {
            ensureDefaultWarehouse(store);
        }
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .companyId(store.getCompanyId()).storeId(store.getId()).category(AuditCategory.DATA)
                .action("STORE_CREATED").entityType("store").entityId(store.getId())
                .details(Map.of("code", store.getCode(), "name", store.getName(),
                        "warehouseEnabled", store.isWarehouseEnabled())).build());
        return store;
    }

    @Transactional(readOnly = true)
    public StoreDto get(UUID storeId) {
        return toDto(load(storeId));
    }

    /** Updates a store. Requires STORE_MANAGE (checked by the controller); toggling warehouses requires WAREHOUSE_MANAGE. */
    @Transactional
    public StoreDto update(UUID storeId, UpdateStoreRequest request) {
        Store store = load(storeId);
        if (!store.getVersion().equals(request.version())) {
            throw new ObjectOptimisticLockingFailureException(Store.class, storeId);
        }
        StoreDetails details = request.store();
        Company company = companyRepository.findById(store.getCompanyId()).orElseThrow();
        StoreDto before = toDto(store);

        if (StringUtils.hasText(details.code()) && !details.code().equalsIgnoreCase(store.getCode())) {
            store.setCode(resolveCode(company, details.code()));
        }
        apply(store, company, details);
        store.setStatus(request.status());

        if (details.warehouseEnabled() != store.isWarehouseEnabled()) {
            AuthorizedContext ctx = contextResolver.forStore(SecurityUtils.currentUserId(), storeId).orElseThrow();
            authorizationService.require(ctx, "WAREHOUSE_MANAGE");
            if (details.warehouseEnabled()) {
                requireWarehouses(store.getOrganizationId());
            }
            store.setWarehouseEnabled(details.warehouseEnabled());
            if (details.warehouseEnabled()) {
                ensureDefaultWarehouse(store);
            } else {
                // The store itself becomes the stock location again. Warehouses are kept (inactive) for history.
                warehouseRepository.findByStoreIdOrderByName(storeId).forEach(w -> {
                    w.setStatus("INACTIVE");
                    warehouseRepository.save(w);
                });
            }
        }
        store = storeRepository.saveAndFlush(store);
        StoreDto after = toDto(store);
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA).action("STORE_UPDATED")
                .entityType("store").entityId(storeId).before(before).after(after).build());
        return after;
    }

    // ------------------------------------------------------------ warehouses & branches

    @Transactional(readOnly = true)
    public List<WarehouseDto> warehouses(UUID storeId) {
        load(storeId);
        return warehouseRepository.findByStoreIdOrderByName(storeId).stream().map(mapper::toDto).toList();
    }

    @Transactional
    public WarehouseDto addWarehouse(UUID storeId, WarehouseRequest request) {
        Store store = load(storeId);
        requireWarehouses(store.getOrganizationId());
        if (!store.isWarehouseEnabled()) {
            throw BusinessException.badRequest("WAREHOUSE_DISABLED",
                    "Enable warehouse support for this store before adding warehouses");
        }
        Warehouse w = new Warehouse();
        w.setTenantId(store.getTenantId());
        w.setStoreId(storeId);
        w.setCode(request.code().toUpperCase(Locale.ROOT));
        w.setName(request.name().trim());
        w.setAddressLine1(request.addressLine1());
        w.setCity(request.city());
        w.setDefaultWarehouse(!warehouseRepository.existsByStoreIdAndDefaultWarehouseTrue(storeId));
        w = warehouseRepository.saveAndFlush(w);
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA).action("WAREHOUSE_CREATED")
                .entityType("warehouse").entityId(w.getId()).details(Map.of("code", w.getCode())).build());
        return mapper.toDto(w);
    }

    @Transactional(readOnly = true)
    public List<BranchDto> branches(UUID storeId) {
        load(storeId);
        return branchRepository.findByStoreIdOrderByName(storeId).stream().map(mapper::toDto).toList();
    }

    @Transactional
    public BranchDto addBranch(UUID storeId, BranchRequest request) {
        Store store = load(storeId);
        requireBranches(store.getOrganizationId());
        String code = request.code().toUpperCase(Locale.ROOT);
        if (branchRepository.existsByStoreIdAndCodeIgnoreCase(storeId, code)) {
            throw BusinessException.conflict("BRANCH_CODE_EXISTS", "Branch code " + code + " already exists");
        }
        Branch b = new Branch();
        b.setTenantId(store.getTenantId());
        b.setStoreId(storeId);
        b.setCode(code);
        b.setName(request.name().trim());
        b.setAddressLine1(request.addressLine1());
        b.setCity(request.city());
        b.setStateCode(blankToNull(request.stateCode()));
        b.setPincode(blankToNull(request.pincode()));
        b = branchRepository.saveAndFlush(b);
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA).action("BRANCH_CREATED")
                .entityType("branch").entityId(b.getId()).details(Map.of("code", code)).build());
        return mapper.toDto(b);
    }

    @Transactional
    public BranchDto updateBranch(UUID storeId, UUID branchId, BranchRequest request) {
        Store store = load(storeId);
        Branch b = branchRepository.findByIdAndStoreId(branchId, storeId).orElseThrow(() -> BusinessException.notFound("Branch"));
        BranchDto before = mapper.toDto(b);
        String code = request.code().toUpperCase(Locale.ROOT);
        if (branchRepository.existsOtherWithCode(storeId, code, branchId)) {
            throw BusinessException.conflict("BRANCH_CODE_EXISTS", "Branch code " + code + " already exists");
        }
        b.setCode(code);
        b.setName(request.name().trim());
        b.setAddressLine1(blankToNull(request.addressLine1()));
        b.setCity(blankToNull(request.city()));
        b.setStateCode(blankToNull(request.stateCode()));
        b.setPincode(blankToNull(request.pincode()));
        BranchDto after = mapper.toDto(branchRepository.saveAndFlush(b));
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA).action("BRANCH_UPDATED")
                .entityType("branch").entityId(branchId).before(before).after(after).build());
        return after;
    }

    @Transactional
    public BranchDto setBranchStatus(UUID storeId, UUID branchId, boolean active) {
        Store store = load(storeId);
        Branch b = branchRepository.findByIdAndStoreId(branchId, storeId).orElseThrow(() -> BusinessException.notFound("Branch"));
        if (active) {
            requireBranches(store.getOrganizationId());
        }
        String status = active ? "ACTIVE" : "INACTIVE";
        if (!status.equals(b.getStatus())) {
            b.setStatus(status);
            b = branchRepository.saveAndFlush(b);
            auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                    .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA)
                    .action(active ? "BRANCH_ACTIVATED" : "BRANCH_DEACTIVATED").entityType("branch").entityId(branchId)
                    .details(Map.of("code", b.getCode())).build());
        }
        return mapper.toDto(b);
    }

    @Transactional
    public WarehouseDto updateWarehouse(UUID storeId, UUID warehouseId, WarehouseRequest request) {
        Store store = load(storeId);
        Warehouse w = warehouseRepository.findByIdAndStoreId(warehouseId, storeId)
                .orElseThrow(() -> BusinessException.notFound("Warehouse"));
        WarehouseDto before = mapper.toDto(w);
        String code = request.code().toUpperCase(Locale.ROOT);
        if (warehouseRepository.existsOtherWithCode(storeId, code, warehouseId)) {
            throw BusinessException.conflict("WAREHOUSE_CODE_EXISTS", "Warehouse code " + code + " already exists");
        }
        w.setCode(code);
        w.setName(request.name().trim());
        w.setAddressLine1(blankToNull(request.addressLine1()));
        w.setCity(blankToNull(request.city()));
        WarehouseDto after = mapper.toDto(warehouseRepository.saveAndFlush(w));
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA).action("WAREHOUSE_UPDATED")
                .entityType("warehouse").entityId(warehouseId).before(before).after(after).build());
        return after;
    }

    /**
     * Activates or deactivates a warehouse. The default warehouse cannot be deactivated while
     * warehouse mode is on (make another warehouse the default, or turn warehouse mode off).
     */
    @Transactional
    public WarehouseDto setWarehouseStatus(UUID storeId, UUID warehouseId, boolean active) {
        Store store = load(storeId);
        Warehouse w = warehouseRepository.findByIdAndStoreId(warehouseId, storeId)
                .orElseThrow(() -> BusinessException.notFound("Warehouse"));
        if (active) {
            requireWarehouses(store.getOrganizationId());
        }
        if (active && !store.isWarehouseEnabled()) {
            throw BusinessException.badRequest("WAREHOUSE_DISABLED", "Enable warehouse support for this store first");
        }
        if (!active && w.isDefaultWarehouse()) {
            throw BusinessException.badRequest("WAREHOUSE_DEFAULT",
                    "The default warehouse cannot be deactivated. Make another warehouse the default first.");
        }
        String status = active ? "ACTIVE" : "INACTIVE";
        if (!status.equals(w.getStatus())) {
            w.setStatus(status);
            w = warehouseRepository.saveAndFlush(w);
            auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                    .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA)
                    .action(active ? "WAREHOUSE_ACTIVATED" : "WAREHOUSE_DEACTIVATED").entityType("warehouse")
                    .entityId(warehouseId).details(Map.of("code", w.getCode())).build());
        }
        return mapper.toDto(w);
    }

    @Transactional
    public WarehouseDto makeDefaultWarehouse(UUID storeId, UUID warehouseId) {
        Store store = load(storeId);
        Warehouse w = warehouseRepository.findByIdAndStoreId(warehouseId, storeId)
                .orElseThrow(() -> BusinessException.notFound("Warehouse"));
        if (!"ACTIVE".equals(w.getStatus())) {
            throw BusinessException.badRequest("WAREHOUSE_INACTIVE", "Only an active warehouse can be the default");
        }
        if (w.isDefaultWarehouse()) {
            return mapper.toDto(w);
        }
        warehouseRepository.findByStoreIdAndDefaultWarehouseTrue(storeId).ifPresent(current -> {
            current.setDefaultWarehouse(false);
            warehouseRepository.saveAndFlush(current);
        });
        w.setDefaultWarehouse(true);
        w = warehouseRepository.saveAndFlush(w);
        auditService.record(AuditEvent.builder().tenantId(store.getTenantId()).organizationId(store.getOrganizationId())
                .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.DATA)
                .action("WAREHOUSE_DEFAULT_CHANGED").entityType("warehouse").entityId(warehouseId)
                .details(Map.of("code", w.getCode())).build());
        return mapper.toDto(w);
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
                .companyId(store.getCompanyId()).storeId(storeId).category(AuditCategory.CONFIGURATION)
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

    private void requireWarehouses(UUID orgId) {
        moduleAccess.requireFeature(orgId, "WAREHOUSES",
                "Warehouses are turned off for this organization. Turn the feature on in Modules and features.");
    }

    private void requireBranches(UUID orgId) {
        moduleAccess.requireFeature(orgId, "BRANCHES",
                "Branches are turned off for this organization. Turn the feature on in Modules and features.");
    }

    private void apply(Store store, Company company, StoreDetails d) {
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

        CompanyGstRegistration reg = resolveGstRegistration(company, d.gstRegistrationId());
        store.setGstRegistrationId(reg != null ? reg.getId() : null);
        String stateCode = blankToNull(d.stateCode());
        if (reg != null) {
            if (stateCode != null && !stateCode.equals(reg.getStateCode())) {
                throw BusinessException.badRequest("STATE_GSTIN_MISMATCH",
                        "The store's state must match the state of its GST registration (" + reg.getStateCode() + ")");
            }
            stateCode = reg.getStateCode();
        }
        store.setStateCode(stateCode);
    }

    /** Explicit registration (must belong to the company), else the company's primary registration, else none. */
    private CompanyGstRegistration resolveGstRegistration(Company company, UUID requestedId) {
        if (requestedId != null) {
            return gstRepository.findByIdAndCompanyId(requestedId, company.getId())
                    .orElseThrow(() -> BusinessException.badRequest("INVALID_GST_REGISTRATION",
                            "GST registration does not belong to this company"));
        }
        return gstRepository.findByCompanyIdOrderByGstin(company.getId()).stream()
                .filter(CompanyGstRegistration::isPrimary).findFirst().orElse(null);
    }

    private String resolveCode(Company company, String requested) {
        if (StringUtils.hasText(requested)) {
            String code = requested.trim().toUpperCase(Locale.ROOT);
            if (storeRepository.existsByOrganizationIdAndCodeIgnoreCase(company.getOrganizationId(), code)) {
                throw BusinessException.conflict("STORE_CODE_EXISTS", "Store code " + code + " is already used");
            }
            return code;
        }
        String code;
        do {
            code = sequenceService.next(company.getTenantId(), "STORE_CODE", "ORGANIZATION",
                    company.getOrganizationId(), "ALL", "ST", 3);
        } while (storeRepository.existsByOrganizationIdAndCodeIgnoreCase(company.getOrganizationId(), code));
        return code;
    }

    private void ensureDefaultWarehouse(Store store) {
        List<Warehouse> existing = warehouseRepository.findByStoreIdOrderByName(store.getId());
        if (existing.isEmpty()) {
            Warehouse w = new Warehouse();
            w.setTenantId(store.getTenantId());
            w.setStoreId(store.getId());
            w.setCode(DEFAULT_WAREHOUSE_CODE);
            w.setName(store.getName() + " - Main warehouse");
            w.setCity(store.getCity());
            w.setDefaultWarehouse(true);
            warehouseRepository.save(w);
        } else {
            existing.forEach(w -> {
                w.setStatus("ACTIVE");
                warehouseRepository.save(w);
            });
        }
    }

    private Store load(UUID storeId) {
        return storeRepository.findById(storeId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, storeId));
    }

    private StoreDto toDto(Store store) {
        return toDtos(List.of(store)).get(0);
    }

    private List<StoreDto> toDtos(List<Store> stores) {
        Map<UUID, String> companyNames = companyRepository.findAllById(
                        stores.stream().map(Store::getCompanyId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(Company::getId, Company::getName));
        Map<UUID, String> gstins = gstRepository.findAllById(stores.stream().map(Store::getGstRegistrationId)
                        .filter(java.util.Objects::nonNull).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(CompanyGstRegistration::getId, CompanyGstRegistration::getGstin));
        return stores.stream()
                .map(s -> mapper.toDto(s, companyNames.get(s.getCompanyId()),
                        s.getGstRegistrationId() == null ? null : gstins.get(s.getGstRegistrationId())))
                .toList();
    }

    private static String blankToNull(String v) {
        return StringUtils.hasText(v) ? v.trim() : null;
    }
}
