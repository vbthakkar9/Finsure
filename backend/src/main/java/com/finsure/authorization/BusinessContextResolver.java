package com.finsure.authorization;

import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Turns the business context requested by the client (X-Organization-Id, X-Company-Id,
 * X-Store-Id headers) into an {@link AuthorizedContext}, validating every id against the
 * database. Header values are untrusted input. They only express what the client asks for.
 *
 * <ul>
 *   <li>The organization must be one where the user has an ACTIVE membership. If no header is
 *       sent and the user belongs to exactly one organization, that organization is used.</li>
 *   <li>A store's company and organization are always taken from the database.</li>
 *   <li>Company/store context additionally requires at least one effective role at that scope.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class BusinessContextResolver {

    public static final String ORGANIZATION_HEADER = "X-Organization-Id";
    public static final String COMPANY_HEADER = "X-Company-Id";
    public static final String STORE_HEADER = "X-Store-Id";

    private final AuthorizationRepository repository;

    /** Resolves the context requested by the current HTTP request. */
    public AuthorizedContext resolve(UUID userId) {
        HttpServletRequest request = ClientInfo.currentRequest()
                .orElseThrow(() -> new IllegalStateException("No current HTTP request"));
        return resolve(userId,
                parse(request.getHeader(ORGANIZATION_HEADER), ORGANIZATION_HEADER),
                parse(request.getHeader(COMPANY_HEADER), COMPANY_HEADER),
                parse(request.getHeader(STORE_HEADER), STORE_HEADER));
    }

    /** Resolves the organization-level context only, ignoring any company/store selection. */
    public AuthorizedContext resolveOrganization(UUID userId) {
        AuthorizedContext ctx = resolve(userId);
        return new AuthorizedContext(ctx.userId(), ctx.tenantId(), ctx.organizationId(), null, null);
    }

    public AuthorizedContext resolve(UUID userId, UUID requestedOrgId, UUID requestedCompanyId, UUID requestedStoreId) {
        UUID orgId = requestedOrgId != null ? requestedOrgId : defaultOrganization(userId);
        UUID tenantId = repository.findMembershipTenant(userId, orgId)
                .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.ORGANIZATION, orgId));

        UUID companyId = null;
        UUID storeId = null;
        if (requestedStoreId != null) {
            AuthorizationRepository.StoreRef store = repository.findStore(requestedStoreId)
                    .filter(s -> s.organizationId().equals(orgId))
                    .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.STORE, requestedStoreId));
            if (requestedCompanyId != null && !requestedCompanyId.equals(store.companyId())) {
                throw BusinessException.badRequest("CONTEXT_MISMATCH", "Store does not belong to the selected company");
            }
            companyId = store.companyId();
            storeId = store.id();
        } else if (requestedCompanyId != null) {
            AuthorizationRepository.CompanyRef company = repository.findCompany(requestedCompanyId)
                    .filter(c -> c.organizationId().equals(orgId))
                    .orElseThrow(() -> new ContextAccessDeniedException(ScopeType.COMPANY, requestedCompanyId));
            companyId = company.id();
        }

        if (companyId != null && !repository.hasAnyEffectiveRole(userId, orgId, companyId, storeId)) {
            throw new ContextAccessDeniedException(storeId != null ? ScopeType.STORE : ScopeType.COMPANY,
                    Objects.requireNonNullElse(storeId, companyId));
        }
        return new AuthorizedContext(userId, tenantId, orgId, companyId, storeId);
    }

    /** Context of a specific store, looked up from the database (e.g. a path variable). */
    public Optional<AuthorizedContext> forStore(UUID userId, UUID storeId) {
        return repository.findStore(storeId).flatMap(store ->
                repository.findMembershipTenant(userId, store.organizationId())
                        .map(tenant -> new AuthorizedContext(userId, tenant, store.organizationId(), store.companyId(), store.id())));
    }

    /** Context of a specific company, looked up from the database. */
    public Optional<AuthorizedContext> forCompany(UUID userId, UUID companyId) {
        return repository.findCompany(companyId).flatMap(company ->
                repository.findMembershipTenant(userId, company.organizationId())
                        .map(tenant -> new AuthorizedContext(userId, tenant, company.organizationId(), company.id(), null)));
    }

    /** Context of a specific organization, if the user is an active member. */
    public Optional<AuthorizedContext> forOrganization(UUID userId, UUID orgId) {
        return repository.findMembershipTenant(userId, orgId)
                .map(tenant -> new AuthorizedContext(userId, tenant, orgId, null, null));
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
