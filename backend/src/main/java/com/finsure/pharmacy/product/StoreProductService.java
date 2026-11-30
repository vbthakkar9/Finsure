package com.finsure.pharmacy.product;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.common.exception.BusinessException;
import com.finsure.pharmacy.common.MasterDataSupport;
import com.finsure.pharmacy.product.dto.ProductDtos.StoreSettingDto;
import com.finsure.pharmacy.product.dto.ProductDtos.StoreSettingRequest;
import com.finsure.pharmacy.product.entity.Product;
import com.finsure.pharmacy.product.entity.StoreProductSetting;
import com.finsure.pharmacy.product.repository.ProductRepository;
import com.finsure.pharmacy.product.repository.StoreProductSettingRepository;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.store.entity.Store;
import com.finsure.store.repository.StoreRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.finsure.pharmacy.common.MasterDataSupport.text;

/**
 * Store-level overrides of the shared catalogue: selling price (at most the MRP), stock levels,
 * shelf location and whether the store sells the product. Changing them needs
 * PRODUCT_PRICE_MANAGE at that store.
 */
@Service
@RequiredArgsConstructor
public class StoreProductService {

    static final String PRICE_MANAGE = "PRODUCT_PRICE_MANAGE";

    private final ProductRepository productRepository;
    private final StoreProductSettingRepository settingRepository;
    private final StoreRepository storeRepository;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final MasterDataSupport support;
    private final AuditService auditService;

    /** Settings of the product in every store of the organization the user can access. */
    @Transactional(readOnly = true)
    public List<StoreSettingDto> list(UUID productId) {
        AuthorizedContext ctx = support.context(ProductService.VIEW);
        Product product = productRepository.findByIdAndOrganizationId(productId, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Product"));
        Set<UUID> accessible = authorizationService.accessibleStoreIds(ctx);
        if (ctx.storeId() != null) {
            accessible.retainAll(Set.of(ctx.storeId()));
        }
        Map<UUID, StoreProductSetting> settings = settingRepository.findByProductId(productId).stream()
                .collect(Collectors.toMap(StoreProductSetting::getStoreId, s -> s));
        return storeRepository.findByOrganizationIdOrderByName(ctx.organizationId()).stream()
                .filter(s -> accessible.contains(s.getId()))
                .map(store -> toDto(product, store, settings.get(store.getId()),
                        authorizationService.can(storeContext(ctx, store.getId()), PRICE_MANAGE)))
                .toList();
    }

    @Transactional
    public StoreSettingDto save(UUID productId, UUID storeId, StoreSettingRequest request) {
        AuthorizedContext ctx = requireStore(storeId);
        Store store = storeRepository.findById(storeId).orElseThrow();
        Product product = productRepository.lockByIdAndOrganizationId(productId, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Product"));
        ProductPriceRules.validateStorePrice(request.sellingPrice(), product.getMrp());

        StoreProductSetting setting = settingRepository.findByStoreIdAndProductId(storeId, productId).orElse(null);
        StoreSettingDto before = null;
        if (setting == null) {
            if (request.version() != null) {
                throw new ObjectOptimisticLockingFailureException(StoreProductSetting.class, productId);
            }
            setting = new StoreProductSetting();
            setting.setTenantId(ctx.tenantId());
            setting.setOrganizationId(ctx.organizationId());
            setting.setStoreId(storeId);
            setting.setProductId(productId);
        } else {
            MasterDataSupport.checkVersion(setting.getVersion(), request.version(), StoreProductSetting.class, setting.getId());
            before = toDto(product, store, setting, true);
        }
        setting.setSellingPrice(request.sellingPrice());
        setting.setMinStock(request.minStock());
        setting.setReorderLevel(request.reorderLevel());
        setting.setReorderQuantity(request.reorderQuantity());
        setting.setActive(request.active());
        setting.setShelfLocation(text(request.shelfLocation()));
        setting = settingRepository.saveAndFlush(setting);
        StoreSettingDto after = toDto(product, store, setting, true);
        audit(ctx, product, "STORE_PRODUCT_UPDATED", before, after);
        return after;
    }

    /** Removes the store's overrides: the store uses the catalogue values again. */
    @Transactional
    public StoreSettingDto reset(UUID productId, UUID storeId) {
        AuthorizedContext ctx = requireStore(storeId);
        Store store = storeRepository.findById(storeId).orElseThrow();
        Product product = productRepository.lockByIdAndOrganizationId(productId, ctx.organizationId())
                .orElseThrow(() -> BusinessException.notFound("Product"));
        settingRepository.findByStoreIdAndProductId(storeId, productId).ifPresent(setting -> {
            StoreSettingDto before = toDto(product, store, setting, true);
            settingRepository.delete(setting);
            settingRepository.flush();
            audit(ctx, product, "STORE_PRODUCT_RESET", before, null);
        });
        return toDto(product, store, null, true);
    }

    /** The store's context; the controller has already checked PRODUCT_PRICE_MANAGE there. */
    private AuthorizedContext requireStore(UUID storeId) {
        AuthorizedContext ctx = contextResolver.forStore(SecurityUtils.currentUserId(), storeId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, storeId));
        authorizationService.require(ctx, PRICE_MANAGE);
        return ctx;
    }

    private static AuthorizedContext storeContext(AuthorizedContext ctx, UUID storeId) {
        return new AuthorizedContext(ctx.userId(), ctx.tenantId(), ctx.organizationId(), storeId);
    }

    private void audit(AuthorizedContext ctx, Product product, String action, Object before, Object after) {
        auditService.record(AuditEvent.builder().tenantId(ctx.tenantId()).organizationId(ctx.organizationId())
                .storeId(ctx.storeId()).category(AuditCategory.DATA).action(action).entityType("store_product")
                .entityId(product.getId()).before(before).after(after)
                .details(Map.of("product", product.getCode())).build());
    }

    private static StoreSettingDto toDto(Product product, Store store, StoreProductSetting s, boolean canManage) {
        var values = ProductService.storeValues(product, store.getId(), s);
        return new StoreSettingDto(store.getId(), store.getCode(), store.getName(), s != null,
                s == null ? null : s.getSellingPrice(), values.sellingPrice(), values.minStock(), values.reorderLevel(),
                values.reorderQuantity(), values.activeInStore(), values.shelfLocation(),
                s == null ? null : s.getVersion(), canManage);
    }
}
