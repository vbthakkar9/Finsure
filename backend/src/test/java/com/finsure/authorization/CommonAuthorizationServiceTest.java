package com.finsure.authorization;

import com.finsure.audit.AuditEvent;
import com.finsure.audit.AuditService;
import com.finsure.security.principal.FinsureAuthentication;
import com.finsure.security.principal.FinsurePrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommonAuthorizationServiceTest {

    @Mock
    private AuthorizationRepository repository;
    @Mock
    private BusinessContextResolver resolver;
    @Mock
    private AuditService auditService;
    @Mock
    private com.finsure.subscription.SubscriptionService subscriptionService;

    private CommonAuthorizationService service;
    private final UUID userId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID storeId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();
    private final UUID tenantId = UUID.randomUUID();
    private FinsureAuthentication auth;

    @BeforeEach
    void setUp() {
        service = new CommonAuthorizationService(repository, resolver, auditService, subscriptionService);
        org.mockito.Mockito.lenient().when(subscriptionService.isOrganizationActive(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        auth = new FinsureAuthentication(new FinsurePrincipal(userId, "u@x.test", "sid"));
    }

    @Test
    void grantsWhenDatabaseSaysSoAndQueriesEveryTime() {
        AuthorizedContext ctx = new AuthorizedContext(userId, tenantId, orgId, companyId, storeId);
        when(resolver.resolve(userId)).thenReturn(ctx);
        when(repository.hasPermission(userId, orgId, companyId, storeId, "STORE_VIEW")).thenReturn(true);

        assertThat(service.hasPermission(auth, "STORE_VIEW")).isTrue();
        assertThat(service.hasPermission(auth, "STORE_VIEW")).isTrue();
        // No caching: the database is consulted on each check.
        verify(repository, times(2)).hasPermission(userId, orgId, companyId, storeId, "STORE_VIEW");
        verify(auditService, never()).recordIndependent(any());
    }

    @Test
    void denialIsAudited() {
        AuthorizedContext ctx = new AuthorizedContext(userId, tenantId, orgId, null, null);
        when(resolver.resolve(userId)).thenReturn(ctx);
        when(repository.hasPermission(userId, orgId, null, null, "ORG_MANAGE")).thenReturn(false);

        assertThat(service.hasPermission(auth, "ORG_MANAGE")).isFalse();
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(auditService).recordIndependent(captor.capture());
        assertThat(captor.getValue().action()).isEqualTo("AUTHORIZATION_DENIED");
        assertThat(captor.getValue().details()).containsEntry("permission", "ORG_MANAGE");
    }

    @Test
    void nonFinsureAuthenticationIsNeverGranted() {
        var foreign = new UsernamePasswordAuthenticationToken("x", "y", java.util.List.of());
        assertThat(service.hasPermission(foreign, "STORE_VIEW")).isFalse();
        assertThat(service.hasPermission(null, "STORE_VIEW")).isFalse();
        assertThat(service.isPlatformAdmin(null)).isFalse();
    }

    @Test
    void anyAndAllPermissions() {
        AuthorizedContext ctx = new AuthorizedContext(userId, tenantId, orgId, null, null);
        when(resolver.resolve(userId)).thenReturn(ctx);
        when(repository.effectivePermissions(userId, orgId, null, null)).thenReturn(Set.of("A", "B"));

        assertThat(service.hasAnyPermission(auth, "X", "B")).isTrue();
        assertThat(service.hasAllPermissions(auth, "A", "B")).isTrue();
        assertThat(service.hasAllPermissions(auth, "A", "C")).isFalse();
    }

    @Test
    void storeAccessRequiresMembershipAndRole() {
        when(resolver.forStore(userId, storeId)).thenReturn(Optional.empty());
        assertThat(service.hasStoreAccess(auth, storeId)).isFalse();

        AuthorizedContext ctx = new AuthorizedContext(userId, tenantId, orgId, companyId, storeId);
        when(resolver.forStore(userId, storeId)).thenReturn(Optional.of(ctx));
        when(repository.hasAnyEffectiveRole(userId, orgId, companyId, storeId)).thenReturn(true);
        assertThat(service.hasStoreAccess(auth, storeId)).isTrue();
    }

    @Test
    void requireThrowsAccessDenied() {
        AuthorizedContext ctx = new AuthorizedContext(userId, tenantId, orgId, null, null);
        when(repository.hasPermission(userId, orgId, null, null, "COMPANY_MANAGE")).thenReturn(false);
        assertThatThrownBy(() -> service.require(ctx, "COMPANY_MANAGE")).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void deniedWritePermissionInReadOnlyTenantExplainsTheEndedSubscription() {
        AuthorizedContext ctx = new AuthorizedContext(userId, tenantId, orgId, null, null);
        when(repository.hasPermission(userId, orgId, null, null, "STORE_MANAGE")).thenReturn(false);
        when(repository.isReadOnlyPermission("STORE_MANAGE")).thenReturn(false);
        when(subscriptionService.isOrganizationActive(orgId)).thenReturn(false);
        assertThatThrownBy(() -> service.require(ctx, "STORE_MANAGE"))
                .isInstanceOf(com.finsure.common.exception.BusinessException.class)
                .hasMessageContaining("read-only");
    }
}
