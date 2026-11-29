package com.finsure.authorization;

import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns the business context requested by the client (X-Organization-Id and X-Store-Id headers)
 * into an {@link AuthorizedContext}, validating every id against the database. Header values are
 * untrusted input. They only express what the client asks for.
 *
 * <ul>
 *   <li>The organization must be one where the user has an ACTIVE membership. If no header is
 *       sent and the user belongs to exactly one organization, that organization is used.</li>
 *   <li>A store's organization is always taken from the database.</li>
 *   <li>Store context additionally requires at least one effective role for that store.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class BusinessContextResolver {

    public static final String ORGANIZATION_HEADER = "X-Organization-Id";
    public static final String STORE_HEADER = "X-Store-Id";

    private final AuthorizationRepository repository;

    /** Resolves the context requested by the current HTTP request. */
    public AuthorizedContext resolve(UUID userId) {
        HttpServletRequest request = ClientInfo.currentRequest()
                .orElseThrow(() -> new IllegalStateException("No current HTTP request"));
        return resolve(userId,
                parse(request.getHeader(ORGANIZATION_HEADER), ORGANIZATION_HEADER),
                parse(request.getHeader(STORE_HEADER), STORE_HEADER));
    }

    /** Resolves the organization-level context only, ignoring any store selection. */
    public AuthorizedContext resolveOrganization(UUID userId) {
        return resolve(userId).organizationLevel();
    }

    public AuthorizedContext resolve(UUID userId, UUID requestedOrgId, UUID requestedStoreId) {
        UUID orgId = requestedOrgId != null ? requestedOrgId : defaultOrganization(userId);
        UUID tenantId = repository.findMembershipTenant(userId, orgId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, orgId));

        UUID storeId = null;
        if (requestedStoreId != null) {
            AuthorizationRepository.StoreRef store = repository.findStore(requestedStoreId)
                    .filter(s -> s.organizationId().equals(orgId))
                    .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, requestedStoreId));
            if (!repository.hasAnyEffectiveRole(userId, orgId, store.id())) {
                throw new ContextAccessDeniedException(ScopeType.STORE, store.id());
            }
            storeId = store.id();
        }
        return new AuthorizedContext(userId, tenantId, orgId, storeId);
    }

    /** Context of a specific store, looked up from the database (e.g. a path variable). */
    public Optional<AuthorizedContext> forStore(UUID userId, UUID storeId) {
        return repository.findStore(storeId).flatMap(store ->
                repository.findMembershipTenant(userId, store.organizationId())
                        .map(tenant -> new AuthorizedContext(userId, tenant, store.organizationId(), store.id())));
    }

    /** Context of a specific organization, if the user is an active member. */
    public Optional<AuthorizedContext> forOrganization(UUID userId, UUID orgId) {
        return repository.findMembershipTenant(userId, orgId)
                .map(tenant -> new AuthorizedContext(userId, tenant, orgId, null));
    }

    private UUID defaultOrganization(UUID userId) {
        List<UUID> orgs = repository.activeOrganizationIds(userId);
        if (orgs.size() == 1) {
            return orgs.get(0);
        }
        if (orgs.isEmpty()) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "NO_ORGANIZATION", "You are not a member of any organization");
        }
        throw BusinessException.badRequest("CONTEXT_REQUIRED", "Select an organization (X-Organization-Id header)");
    }

    private static UUID parse(String value, String header) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException e) {
            throw BusinessException.badRequest("INVALID_CONTEXT", "Invalid " + header + " header");
        }
    }
}
