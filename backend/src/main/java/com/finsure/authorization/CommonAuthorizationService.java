package com.finsure.authorization;

import com.finsure.audit.AuditCategory;
import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditOutcome;
import com.finsure.audit.AuditService;
import com.finsure.security.principal.FinsurePrincipal;
import com.finsure.security.principal.SecurityUtils;
import com.finsure.subscription.SubscriptionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The single, centralized authorization component for all modules (pharmacy now, hospital later).
 *
 * <p>Every check:
 * <ol>
 *   <li>takes the user id from the authenticated principal (security context);</li>
 *   <li>resolves and validates the requested business context against current memberships;</li>
 *   <li>loads the user's current role assignments and role permissions from the database;</li>
 *   <li>evaluates the required permission and records denials in the audit log.</li>
 * </ol>
 * Nothing is cached, including within a request. Permission changes take effect immediately.
 *
 * <p>Usage from controllers:
 * <pre>@PreAuthorize("@commonAuthorizationService.hasPermission(authentication, 'STORE_VIEW')")</pre>
 */
@Slf4j
@Service("commonAuthorizationService")
@RequiredArgsConstructor
public class CommonAuthorizationService {

    private final AuthorizationRepository repository;
    private final BusinessContextResolver contextResolver;
    private final AuditService auditService;
    private final SubscriptionService subscriptionService;

    // ------------------------------------------------------------------
    // Context taken from the request headers (validated)
    // ------------------------------------------------------------------

    /** Permission check in the business context requested by the current request. */
    public boolean hasPermission(Authentication authentication, String permission) {
        return userId(authentication)
                .map(uid -> check(contextResolver.resolve(uid), permission, true))
                .orElse(false);
    }

    public boolean hasAnyPermission(Authentication authentication, String... permissions) {
        Optional<UUID> uid = userId(authentication);
        if (uid.isEmpty()) {
            return false;
        }
        AuthorizedContext ctx = contextResolver.resolve(uid.get());
        Set<String> effective = effectivePermissions(ctx);
        boolean allowed = Arrays.stream(permissions).anyMatch(effective::contains);
        if (!allowed) {
            recordDenial(ctx, String.join("|", permissions));
        }
        return allowed;
    }

    public boolean hasAllPermissions(Authentication authentication, String... permissions) {
        Optional<UUID> uid = userId(authentication);
        if (uid.isEmpty()) {
            return false;
        }
        AuthorizedContext ctx = contextResolver.resolve(uid.get());
        Set<String> effective = effectivePermissions(ctx);
        boolean allowed = Arrays.stream(permissions).allMatch(effective::contains);
        if (!allowed) {
            recordDenial(ctx, String.join("&", permissions));
        }
        return allowed;
    }

    // ------------------------------------------------------------------
    // Explicit resources (e.g. path variables), looked up in the database
    // ------------------------------------------------------------------

    /** The user is an active member of the organization. */
    public boolean hasOrganizationAccess(Authentication authentication, UUID organizationId) {
        return userId(authentication)
                .flatMap(uid -> contextResolver.forOrganization(uid, organizationId))
                .isPresent();
    }

    /** The user holds at least one role effective for the company (organization or company role). */
    public boolean hasCompanyAccess(Authentication authentication, UUID companyId) {
        return userId(authentication)
                .flatMap(uid -> contextResolver.forCompany(uid, companyId))
                .map(ctx -> repository.hasAnyEffectiveRole(ctx.userId(), ctx.organizationId(), ctx.companyId(), null))
                .orElse(false);
    }

    /** The user holds at least one role effective for the store (organization, company or store role). */
    public boolean hasStoreAccess(Authentication authentication, UUID storeId) {
        return userId(authentication)
                .flatMap(uid -> contextResolver.forStore(uid, storeId))
                .map(ctx -> repository.hasAnyEffectiveRole(ctx.userId(), ctx.organizationId(), ctx.companyId(), ctx.storeId()))
                .orElse(false);
    }

    public boolean hasOrganizationPermission(Authentication authentication, UUID organizationId, String permission) {
        return userId(authentication)
                .flatMap(uid -> contextResolver.forOrganization(uid, organizationId))
                .map(ctx -> check(ctx, permission, true))
                .orElseGet(() -> deniedUnknown(authentication, ScopeType.ORGANIZATION, organizationId, permission));
    }

    public boolean hasCompanyPermission(Authentication authentication, UUID companyId, String permission) {
        return userId(authentication)
                .flatMap(uid -> contextResolver.forCompany(uid, companyId))
                .map(ctx -> check(ctx, permission, true))
                .orElseGet(() -> deniedUnknown(authentication, ScopeType.COMPANY, companyId, permission));
    }

    public boolean hasStorePermission(Authentication authentication, UUID storeId, String permission) {
        return userId(authentication)
                .flatMap(uid -> contextResolver.forStore(uid, storeId))
                .map(ctx -> check(ctx, permission, true))
                .orElseGet(() -> deniedUnknown(authentication, ScopeType.STORE, storeId, permission));
    }

    public boolean isPlatformAdmin(Authentication authentication) {
        return userId(authentication).map(repository::isActivePlatformAdmin).orElse(false);
    }

    // ------------------------------------------------------------------
    // Programmatic API for services
    // ------------------------------------------------------------------

    /** Effective permission codes in an already-validated context (fresh DB query). */
    public Set<String> effectivePermissions(AuthorizedContext ctx) {
        return repository.effectivePermissions(ctx.userId(), ctx.organizationId(), ctx.companyId(), ctx.storeId());
    }

    /** Store ids of the context's organization that the user may access (fresh DB query). */
    public Set<UUID> accessibleStoreIds(AuthorizedContext ctx) {
        return new java.util.HashSet<>(repository.accessibleStoreIds(ctx.userId(), ctx.organizationId()));
    }

    /** Company ids where the user has organization- or company-level access (fresh DB query). */
    public Set<UUID> fullyAccessibleCompanyIds(AuthorizedContext ctx) {
        return new java.util.HashSet<>(repository.fullyAccessibleCompanyIds(ctx.userId(), ctx.organizationId()));
    }

    public boolean can(AuthorizedContext ctx, String permission) {
        return check(ctx, permission, false);
    }

    /** Throws AccessDeniedException (HTTP 403) and records the denial if the permission is missing. */
    public void require(AuthorizedContext ctx, String permission) {
        if (!check(ctx, permission, true)) {
            throw new AccessDeniedException("Missing permission " + permission);
        }
    }

    /** Validates the requested header context for the current user and requires a permission in it. */
    public AuthorizedContext requireInRequestContext(String permission) {
        AuthorizedContext ctx = contextResolver.resolve(SecurityUtils.currentUserId());
        require(ctx, permission);
        return ctx;
    }

    // ------------------------------------------------------------------

    private boolean check(AuthorizedContext ctx, String permission, boolean audit) {
        boolean allowed = repository.hasPermission(ctx.userId(), ctx.organizationId(), ctx.companyId(), ctx.storeId(), permission);
        if (!allowed && audit) {
            recordDenial(ctx, permission);
            // Read-only mode: explain why a change is refused instead of a plain 403.
            if (!repository.isReadOnlyPermission(permission) && !subscriptionService.isOrganizationActive(ctx.organizationId())) {
                throw SubscriptionService.ended();
            }
        }
        return allowed;
    }

    private boolean deniedUnknown(Authentication authentication, ScopeType scope, UUID scopeId, String permission) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("permission", permission);
        details.put("scope", scope.name());
        details.put("scopeId", scopeId);
        details.put("reason", "NOT_A_MEMBER_OR_NOT_FOUND");
        safeAudit(AuditEvent.builder()
                .actorUserId(userId(authentication).orElse(null))
                .category(AuditCategory.SECURITY)
                .action("AUTHORIZATION_DENIED")
                .outcome(AuditOutcome.DENIED)
                .details(details)
                .build());
        return false;
    }

    private void recordDenial(AuthorizedContext ctx, String permission) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("permission", permission);
        details.put("scope", ctx.level().name());
        safeAudit(AuditEvent.builder()
                .tenantId(ctx.tenantId())
                .organizationId(ctx.organizationId())
                .companyId(ctx.companyId())
                .storeId(ctx.storeId())
                .actorUserId(ctx.userId())
                .category(AuditCategory.SECURITY)
                .action("AUTHORIZATION_DENIED")
                .outcome(AuditOutcome.DENIED)
                .details(details)
                .build());
    }

    private void safeAudit(AuditEvent event) {
        try {
            auditService.recordIndependent(event);
        } catch (RuntimeException ex) {
            log.warn("Failed to record authorization denial", ex);
        }
    }

    private static Optional<UUID> userId(Authentication authentication) {
        return SecurityUtils.principalOf(authentication).map(FinsurePrincipal::userId);
    }
}
