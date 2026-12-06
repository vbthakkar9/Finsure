package com.finsure.reporting;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.authorization.ContextAccessDeniedException;
import com.finsure.authorization.ScopeType;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The current user's permissions per store, read once per request (one query per store) instead
 * of one query per check. Reports and the dashboard use it to decide which stores' data to show.
 */
@Component
@RequiredArgsConstructor
public class ReportAccess {

    private final BusinessContextResolver contextResolver;
    private final CommonAuthorizationService authorizationService;
    private final ConfigurationService configurationService;

    /** A snapshot of what the user may see in the stores of the selected context. */
    public record Snapshot(AuthorizedContext header, Map<UUID, Set<String>> permissionsByStore) {

        /** Stores (of the snapshot) where the user holds the permission. */
        public Set<UUID> storesWith(String permission) {
            Set<UUID> out = new LinkedHashSet<>();
            permissionsByStore.forEach((store, perms) -> {
                if (perms.contains(permission)) {
                    out.add(store);
                }
            });
            return out;
        }

        public boolean anyStoreHas(String permission) {
            return permissionsByStore.values().stream().anyMatch(p -> p.contains(permission));
        }

        public boolean allHave(Set<UUID> stores, String permission) {
            return !stores.isEmpty() && stores.stream()
                    .allMatch(s -> permissionsByStore.getOrDefault(s, Set.of()).contains(permission));
        }
    }

    public Snapshot snapshot() {
        AuthorizedContext header = contextResolver.resolve(SecurityUtils.currentUserId());
        Set<UUID> stores = header.storeId() != null ? Set.of(header.storeId())
                : new HashSet<>(authorizationService.accessibleStoreIds(header));
        Map<UUID, Set<String>> perms = new LinkedHashMap<>();
        for (UUID store : stores) {
            perms.put(store, authorizationService.effectivePermissions(
                    new AuthorizedContext(header.userId(), header.tenantId(), header.organizationId(), store)));
        }
        return new Snapshot(header, perms);
    }

    /**
     * The stores a report covers: the header store, or every accessible store with the permission,
     * optionally narrowed to one requested store. 403 when none qualifies.
     */
    public Set<UUID> stores(Snapshot s, String permission, UUID requested) {
        Set<UUID> allowed = s.storesWith(permission);
        if (requested != null) {
            if (!s.permissionsByStore().containsKey(requested)) {
                throw new ContextAccessDeniedException(ScopeType.STORE, requested);
            }
            allowed.retainAll(Set.of(requested));
        }
        if (allowed.isEmpty()) {
            // Explain a read-only subscription or record the denial like any other check.
            UUID store = requested != null ? requested : s.header().storeId();
            if (store != null) {
                authorizationService.require(new AuthorizedContext(s.header().userId(), s.header().tenantId(),
                        s.header().organizationId(), store), permission);
            }
            throw new AccessDeniedException("Missing permission " + permission);
        }
        return allowed;
    }

    /** Today in the store's time zone (the organization's when several stores are covered). */
    public LocalDate today(AuthorizedContext header, Set<UUID> stores) {
        UUID store = stores.size() == 1 ? stores.iterator().next() : null;
        try {
            return LocalDate.now(ZoneId.of(configurationService.getString("general.timezone",
                    new ConfigChain(null, store, header.organizationId()))));
        } catch (RuntimeException e) {
            return LocalDate.now(ZoneId.of("Asia/Kolkata"));
        }
    }

    public int configInt(AuthorizedContext header, UUID store, String key) {
        return configurationService.getInt(key, new ConfigChain(null, store, header.organizationId()));
    }
}
