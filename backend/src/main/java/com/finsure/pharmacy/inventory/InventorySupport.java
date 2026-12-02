package com.finsure.pharmacy.inventory;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.configuration.sequence.NumberSequenceService;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Inventory permissions, store contexts, store-local dates and document numbers.
 */
@Component
@RequiredArgsConstructor
public class InventorySupport {

    public static final String VIEW = "INVENTORY_VIEW";
    public static final String VALUATION_VIEW = "INVENTORY_VALUATION_VIEW";
    public static final String OPENING = "INVENTORY_OPENING";
    public static final String ADJUST = "INVENTORY_ADJUST";
    public static final String APPROVE = "INVENTORY_APPROVE";
    public static final String TRANSFER = "INVENTORY_TRANSFER";

    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final ConfigurationService configurationService;
    private final NumberSequenceService sequenceService;

    /** The validated header context (organization, optionally a store), without a permission check. */
    public AuthorizedContext headerContext() {
        return contextResolver.resolve(SecurityUtils.currentUserId());
    }

    /** The user's context at a store of the header organization; 403 if the user can't access it. */
    public AuthorizedContext storeContext(AuthorizedContext header, UUID storeId) {
        AuthorizedContext ctx = contextResolver.forStore(header.userId(), storeId)
                .filter(c -> c.organizationId().equals(header.organizationId()))
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, storeId));
        return ctx;
    }

    public AuthorizedContext requireAtStore(AuthorizedContext header, UUID storeId, String permission) {
        AuthorizedContext ctx = storeContext(header, storeId);
        authorizationService.require(ctx, permission);
        return ctx;
    }

    /** The header context's store, where the user must hold the permission (document work needs a store). */
    public AuthorizedContext requireStoreHeader(String permission) {
        AuthorizedContext ctx = headerContext();
        if (ctx.storeId() == null) {
            throw com.finsure.common.exception.BusinessException.badRequest("STORE_REQUIRED",
                    "Select a store to work with stock");
        }
        authorizationService.require(ctx, permission);
        return ctx;
    }

    public boolean can(AuthorizedContext ctx, String permission) {
        return authorizationService.can(ctx, permission);
    }

    /**
     * Stores whose data a report may show: the header store, or (at organization level) every
     * accessible store where the user holds the permission, optionally narrowed to one store.
     */
    public Set<UUID> storesWith(AuthorizedContext header, String permission, UUID requestedStoreId) {
        Set<UUID> candidates;
        if (header.storeId() != null) {
            candidates = Set.of(header.storeId());
        } else {
            candidates = authorizationService.accessibleStoreIds(header);
        }
        if (requestedStoreId != null) {
            if (!candidates.contains(requestedStoreId)) {
                throw new ContextAccessDeniedException(ScopeType.STORE, requestedStoreId);
            }
            candidates = Set.of(requestedStoreId);
        }
        Set<UUID> allowed = new LinkedHashSet<>();
        for (UUID storeId : candidates) {
            AuthorizedContext ctx = withStore(header, storeId);
            if (authorizationService.can(ctx, permission)) {
                allowed.add(storeId);
            }
        }
        if (allowed.isEmpty()) {
            if (candidates.size() == 1) {
                authorizationService.require(withStore(header, candidates.iterator().next()), permission);
            }
            throw new AccessDeniedException("Missing permission " + permission);
        }
        return allowed;
    }

    public static AuthorizedContext withStore(AuthorizedContext ctx, UUID storeId) {
        return new AuthorizedContext(ctx.userId(), ctx.tenantId(), ctx.organizationId(), storeId);
    }

    public boolean configBoolean(AuthorizedContext storeCtx, String key) {
        return configurationService.getBoolean(key, storeChain(storeCtx));
    }

    public int configInt(AuthorizedContext storeCtx, String key) {
        return configurationService.getInt(key, storeChain(storeCtx));
    }

    public String configString(AuthorizedContext ctx, String key) {
        return configurationService.getString(key, storeChain(ctx));
    }

    /** Today in the store's time zone. */
    public LocalDate today(AuthorizedContext storeCtx) {
        try {
            return LocalDate.now(ZoneId.of(configurationService.getString("general.timezone", storeChain(storeCtx))));
        } catch (RuntimeException e) {
            return LocalDate.now(ZoneId.of("Asia/Kolkata"));
        }
    }

    /** Financial year label of a date, e.g. "26-27" for April 2026 – March 2027, or "2026". */
    public static String financialYear(LocalDate date, int startMonth) {
        if (startMonth <= 1) {
            return String.valueOf(date.getYear());
        }
        int start = date.getMonthValue() >= startMonth ? date.getYear() : date.getYear() - 1;
        return String.format("%02d-%02d", start % 100, (start + 1) % 100);
    }

    /** Next document number of the store for the type, e.g. ADJ/26-27/00001 (gap-free per year). */
    public String nextNumber(AuthorizedContext storeCtx, String docType, LocalDate date) {
        return nextNumber(storeCtx, "INVENTORY_" + docType, "inventory." + docType.toLowerCase() + "_prefix", date);
    }

    /** Next number of a store-scoped, per-financial-year series with a configured prefix. */
    public String nextNumber(AuthorizedContext storeCtx, String sequenceKey, String prefixConfigKey, LocalDate date) {
        AuthorizedContext org = storeCtx.organizationLevel();
        String prefix = configurationService.getString(prefixConfigKey, ConfigChain.of(org));
        int startMonth = configurationService.getInt("general.financial_year_start_month", ConfigChain.of(org));
        String year = financialYear(date, startMonth);
        String fullPrefix = (prefix == null || prefix.isEmpty() ? "" : prefix + "/") + year + "/";
        return sequenceService.next(storeCtx.tenantId(), sequenceKey, "STORE", storeCtx.storeId(), year,
                fullPrefix, 5);
    }

    private static ConfigChain storeChain(AuthorizedContext ctx) {
        return new ConfigChain(null, ctx.storeId(), ctx.organizationId());
    }
}
