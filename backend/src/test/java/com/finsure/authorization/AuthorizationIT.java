package com.finsure.authorization;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Spec scenarios 1-6: multi-store owners, multi-store users, store isolation, immediate
 * permission changes, unauthorized rejection and tenant isolation.
 */
class AuthorizationIT extends AbstractIntegrationTest {

    @Test
    void ownerManagesMultipleStoresAndSeesAllInDashboard() throws Exception {
        Owner owner = registerOwner("Chain Pharma");
        UUID second = createStore(owner, "Chain Pharma Ring Road");
        UUID third = createStore(owner, "Chain Pharma Station");

        mvc.perform(withContext(get("/api/v1/stores"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(3)));

        mvc.perform(withContext(get("/api/v1/dashboard/owner"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scope.level", is("ORGANIZATION")))
                .andExpect(jsonPath("$.data.kpis.stores", is(3)))
                .andExpect(jsonPath("$.data.subscription.planCode", is("TEST_STANDARD")));

        for (UUID store : List.of(owner.storeId(), second, third)) {
            mvc.perform(withContext(get("/api/v1/dashboard/owner"), owner.cookie(), owner.orgId(), store))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.scope.level", is("STORE")))
                    .andExpect(jsonPath("$.data.kpis.stores", is(1)));
        }
    }

    @Test
    void userAssignedToTwoStoresAccessesOnlyThoseStores() throws Exception {
        Owner owner = registerOwner("Assigned Pharma");
        UUID storeB = createStore(owner, "Assigned B");
        UUID storeC = createStore(owner, "Assigned C");
        UUID tenant = tenantOf(owner.orgId());

        String email = uniqueEmail("operator");
        UUID operator = createUser(email);
        addOrgMember(tenant, owner.orgId(), operator);
        assignStoreRole(tenant, owner.storeId(), operator, "BILLING_OPERATOR");
        assignStoreRole(tenant, storeB, operator, "BILLING_OPERATOR");
        Cookie cookie = login(email, PASSWORD);

        // Scenario 2: both assigned stores are accessible.
        MvcResult list = mvc.perform(withContext(get("/api/v1/stores"), cookie, owner.orgId(), null))
                .andExpect(status().isOk()).andReturn();
        List<String> ids = new ArrayList<>();
        data(list).forEach(n -> ids.add(n.get("id").asText()));
        assertThat(ids).containsExactlyInAnyOrder(owner.storeId().toString(), storeB.toString());

        mvc.perform(withContext(get("/api/v1/stores/" + storeB), cookie, owner.orgId(), storeB))
                .andExpect(status().isOk());
        mvc.perform(withContext(get("/api/v1/dashboard/owner"), cookie, owner.orgId(), owner.storeId()))
                .andExpect(status().isOk());

        // Scenario 3: the unassigned store is blocked, by path and by context header.
        mvc.perform(withContext(get("/api/v1/stores/" + storeC), cookie, owner.orgId(), null))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(get("/api/v1/dashboard/owner"), cookie, owner.orgId(), storeC))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code", is("CONTEXT_ACCESS_DENIED")));
        // Organization-wide ("All stores") view requires an organization-level role.
        mvc.perform(withContext(get("/api/v1/dashboard/owner"), cookie, owner.orgId(), null))
                .andExpect(status().isForbidden());
        // Billing operators cannot manage stores.
        mvc.perform(withContext(put("/api/v1/stores/" + storeB), cookie, owner.orgId(), storeB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("store", Map.of("name", "Hacked"),
                                "status", "ACTIVE", "version", 0))))
                .andExpect(status().isForbidden());

        Integer denials = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE actor_user_id = ? AND action = 'AUTHORIZATION_DENIED'""",
                Integer.class, operator);
        assertThat(denials).isGreaterThanOrEqualTo(2);
    }

    @Test
    void permissionChangesTakeEffectImmediatelyWithoutNewLogin() throws Exception {
        Owner owner = registerOwner("Immediate Pharma");
        UUID tenant = tenantOf(owner.orgId());
        String email = uniqueEmail("manager");
        UUID manager = createUser(email);
        addOrgMember(tenant, owner.orgId(), manager);
        Cookie cookie = login(email, PASSWORD);

        // No role yet: denied.
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), cookie, owner.orgId(), null))
                .andExpect(status().isForbidden());

        // Grant a store role in the database: allowed on the very next request, same session.
        assignStoreRole(tenant, owner.storeId(), manager, "STORE_MANAGER");
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), cookie, owner.orgId(), null))
                .andExpect(status().isOk());

        // Revoke the role: denied again immediately.
        jdbc.update("DELETE FROM user_store_roles WHERE user_id = ?", manager);
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), cookie, owner.orgId(), null))
                .andExpect(status().isForbidden());

        // Suspending the organization membership also takes effect immediately.
        assignStoreRole(tenant, owner.storeId(), manager, "STORE_MANAGER");
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), cookie, owner.orgId(), null))
                .andExpect(status().isOk());
        jdbc.update("UPDATE organization_members SET status = 'SUSPENDED' WHERE user_id = ?", manager);
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), cookie, owner.orgId(), null))
                .andExpect(status().isForbidden());
    }

    @Test
    void organizationRolesSeeAllStoresAndOnlyOrganizationLevelCreatesStores() throws Exception {
        Owner owner = registerOwner("Org Role Pharma");
        UUID tenant = tenantOf(owner.orgId());
        UUID second = createStore(owner, "Org Role Second");

        // Accountant: organization-level, view only.
        Cookie accountant = orgMemberWithRole(owner, "ACCOUNTANT", "accountant");
        mvc.perform(withContext(get("/api/v1/stores"), accountant, owner.orgId(), null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(2)));
        mvc.perform(withContext(get("/api/v1/stores/" + second), accountant, owner.orgId(), null))
                .andExpect(status().isOk());
        createStoreAs(accountant, owner.orgId(), "Accountant Store").andExpect(status().isForbidden());

        // Store manager: manages its own store but cannot create stores (organization-level permission).
        String email = uniqueEmail("storemgr");
        UUID mgr = createUser(email);
        addOrgMember(tenant, owner.orgId(), mgr);
        assignStoreRole(tenant, second, mgr, "STORE_MANAGER");
        Cookie manager = login(email, PASSWORD);
        mvc.perform(withContext(get("/api/v1/stores"), manager, owner.orgId(), null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)));
        createStoreAs(manager, owner.orgId(), "Manager Store").andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/me/context").cookie(manager))
                .andExpect(jsonPath("$.data[0].canViewAllStores", is(false)))
                .andExpect(jsonPath("$.data[0].stores", hasSize(1)));
    }

    @Test
    void tenantsCannotAccessEachOthersData() throws Exception {
        Owner a = registerOwner("Tenant A Pharma");
        Owner b = registerOwner("Tenant B Pharma");

        // Direct object references across tenants.
        mvc.perform(withContext(get("/api/v1/stores/" + a.storeId()), b.cookie(), b.orgId(), null))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(get("/api/v1/organizations/" + a.orgId()), b.cookie(), null, null))
                .andExpect(status().isForbidden());

        // Forged context headers.
        mvc.perform(withContext(get("/api/v1/stores"), b.cookie(), a.orgId(), null))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(get("/api/v1/dashboard/owner"), b.cookie(), b.orgId(), a.storeId()))
                .andExpect(status().isForbidden());

        // Creating a store in another tenant's organization is rejected.
        createStoreAs(b.cookie(), a.orgId(), "Intrusion").andExpect(status().isForbidden());

        // Configuration of another tenant's store is rejected.
        mvc.perform(withContext(put("/api/v1/configurations/STORE/" + a.storeId() + "/billing.invoice_prefix"),
                        b.cookie(), b.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("value", "HACK"))))
                .andExpect(status().isForbidden());

        // B's own listing never includes A's data.
        MvcResult list = mvc.perform(withContext(get("/api/v1/stores"), b.cookie(), b.orgId(), null))
                .andExpect(status().isOk()).andReturn();
        for (JsonNode s : data(list)) {
            assertThat(s.get("organizationId").asText()).isEqualTo(b.orgId().toString());
        }
    }

    @Test
    void contextTreeDrivesSelectorAndDefaultsSingleOrganization() throws Exception {
        Owner owner = registerOwner("Selector Pharma");
        createStore(owner, "Selector Second");
        // No X-Organization-Id header: the user's single organization is used.
        mvc.perform(get("/api/v1/stores").cookie(owner.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));
        mvc.perform(get("/api/v1/me/context").cookie(owner.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].canViewAllStores", is(true)))
                .andExpect(jsonPath("$.data[0].stores", hasSize(2)));
        mvc.perform(withContext(get("/api/v1/me/permissions"), owner.cookie(), owner.orgId(), owner.storeId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.level", is("STORE")));
    }

    @Test
    void invalidContextHeaderIsRejected() throws Exception {
        Owner owner = registerOwner("Bad Header Pharma");
        mvc.perform(get("/api/v1/stores").cookie(owner.cookie()).header("X-Organization-Id", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_CONTEXT")));
    }

    private org.springframework.test.web.servlet.ResultActions createStoreAs(Cookie cookie, UUID orgId, String name) throws Exception {
        return mvc.perform(withContext(post("/api/v1/stores"), cookie, orgId, null)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name", name))));
    }
}
