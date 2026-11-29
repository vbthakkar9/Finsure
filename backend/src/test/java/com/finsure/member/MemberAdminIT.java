package com.finsure.member;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 2: member administration and store role assignments. */
class MemberAdminIT extends AbstractIntegrationTest {

    @Test
    void suspensionBlocksNextRequestAndReactivationRestoresAccess() throws Exception {
        Owner owner = registerOwner("Suspend Pharma");
        Owner other = registerOwner("Suspend Other Pharma");
        String email = uniqueEmail("staff");
        Cookie staff = acceptAsNewUser(invite(owner, email, "STORE_MANAGER", "STORE", owner.storeId()));
        UUID staffId = userIdOf(email);

        // Member of a second organization, so suspension here must not end their sessions.
        UUID otherTenant = tenantOf(other.orgId());
        addOrgMember(otherTenant, other.orgId(), staffId);
        assignStoreRole(otherTenant, other.storeId(), staffId, "BILLING_OPERATOR");

        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), staff, owner.orgId(), null))
                .andExpect(status().isOk());

        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/suspend"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.member.status", is("SUSPENDED")));

        // Same session, next request: no access to the organization any more.
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), staff, owner.orgId(), null))
                .andExpect(status().isForbidden());
        // Still works in the other organization (session kept).
        mvc.perform(withContext(get("/api/v1/stores/" + other.storeId()), staff, other.orgId(), null))
                .andExpect(status().isOk());

        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/reactivate"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.member.status", is("ACTIVE")));
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), staff, owner.orgId(), null))
                .andExpect(status().isOk());

        Integer audited = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE organization_id = ? AND entity_id = ?
                  AND action IN ('MEMBER_SUSPENDED', 'MEMBER_REACTIVATED')""", Integer.class, owner.orgId(), staffId);
        assertThat(audited).isEqualTo(2);
    }

    @Test
    void suspendingLastMembershipEndsSessions() throws Exception {
        Owner owner = registerOwner("Last Pharma");
        String email = uniqueEmail("only");
        Cookie staff = acceptAsNewUser(invite(owner, email, "BILLING_OPERATOR", "STORE", owner.storeId()));
        UUID staffId = userIdOf(email);

        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/suspend"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").cookie(staff)).andExpect(status().isUnauthorized());
    }

    @Test
    void removalDeletesRolesAndRequiresNewInvitation() throws Exception {
        Owner owner = registerOwner("Remove Pharma");
        String email = uniqueEmail("leaver");
        Cookie staff = acceptAsNewUser(invite(owner, email, "STORE_MANAGER", "STORE", owner.storeId()));
        UUID staffId = userIdOf(email);

        mvc.perform(withContext(delete("/api/v1/users/" + staffId), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk());
        Integer roles = jdbc.queryForObject("SELECT count(*) FROM user_store_roles WHERE user_id = ?", Integer.class, staffId);
        assertThat(roles).isZero();
        String storeMember = jdbc.queryForObject("SELECT status FROM store_members WHERE user_id = ?", String.class, staffId);
        assertThat(storeMember).isEqualTo("REMOVED");
        mvc.perform(get("/api/v1/auth/me").cookie(staff)).andExpect(status().isUnauthorized());

        // Removed members are hidden by default and can only come back by invitation.
        mvc.perform(withContext(get("/api/v1/users"), owner.cookie(), owner.orgId(), null))
                .andExpect(jsonPath("$.data.totalItems", is(1)));
        mvc.perform(withContext(get("/api/v1/users?status=REMOVED"), owner.cookie(), owner.orgId(), null))
                .andExpect(jsonPath("$.data.items", hasSize(1)));
        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/reactivate"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isBadRequest());
        String token = invite(owner, email, "BILLING_OPERATOR", "STORE", owner.storeId());
        mvc.perform(post("/api/v1/invitations/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", PASSWORD))))
                .andExpect(status().isOk());
        mvc.perform(withContext(get("/api/v1/users/" + staffId), owner.cookie(), owner.orgId(), null))
                .andExpect(jsonPath("$.data.member.status", is("ACTIVE")))
                .andExpect(jsonPath("$.data.assignments", hasSize(1)))
                .andExpect(jsonPath("$.data.assignments[0].roleCode", is("BILLING_OPERATOR")));
    }

    @Test
    void ownerSelfAndHigherPrivilegedMembersAreProtected() throws Exception {
        Owner owner = registerOwner("Protect Pharma");
        String adminEmail = uniqueEmail("admin");
        UUID adminId = createUser(adminEmail);
        UUID tenant = tenantOf(owner.orgId());
        addOrgMember(tenant, owner.orgId(), adminId);
        assignOrgRole(tenant, owner.orgId(), adminId, "ORG_ADMIN");
        Cookie admin = login(adminEmail, PASSWORD);

        // Nobody can suspend or remove the organization owner.
        mvc.perform(withContext(post("/api/v1/users/" + owner.userId() + "/suspend"), admin, owner.orgId(), null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code", is("OWNER_PROTECTED")));
        mvc.perform(withContext(delete("/api/v1/users/" + owner.userId()), admin, owner.orgId(), null))
                .andExpect(status().isForbidden());
        // Nobody manages themselves.
        mvc.perform(withContext(post("/api/v1/users/" + owner.userId() + "/suspend"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("SELF_MANAGEMENT")));

        // An org admin cannot suspend a second owner (only an owner manages an owner).
        String coOwnerEmail = uniqueEmail("coowner");
        UUID coOwner = createUser(coOwnerEmail);
        addOrgMember(tenant, owner.orgId(), coOwner);
        assignOrgRole(tenant, owner.orgId(), coOwner, "OWNER");
        mvc.perform(withContext(post("/api/v1/users/" + coOwner + "/suspend"), admin, owner.orgId(), null))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code", is("PRIVILEGE_ESCALATION")));
        // The owner can.
        mvc.perform(withContext(post("/api/v1/users/" + coOwner + "/suspend"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk());

        // Members without USER_MANAGE cannot administer; members without USER_VIEW cannot list.
        String opEmail = uniqueEmail("op");
        UUID op = createUser(opEmail);
        addOrgMember(tenant, owner.orgId(), op);
        assignStoreRole(tenant, owner.storeId(), op, "STORE_MANAGER");
        Cookie opCookie = login(opEmail, PASSWORD);
        mvc.perform(withContext(get("/api/v1/users"), opCookie, owner.orgId(), null))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(post("/api/v1/users/" + adminId + "/suspend"), opCookie, owner.orgId(), null))
                .andExpect(status().isForbidden());
    }

    @Test
    void storeAssignmentChangesContextAndAccess() throws Exception {
        Owner owner = registerOwner("Assign Pharma");
        UUID storeB = createStore(owner, "Assign B");
        String email = uniqueEmail("rotating");
        Cookie staff = acceptAsNewUser(invite(owner, email, "BILLING_OPERATOR", "STORE", owner.storeId()));
        UUID staffId = userIdOf(email);

        mvc.perform(withContext(get("/api/v1/stores/" + storeB), staff, owner.orgId(), null))
                .andExpect(status().isForbidden());

        MvcResult assigned = mvc.perform(withContext(post("/api/v1/users/" + staffId + "/roles"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(assignBody("BILLING_OPERATOR", "STORE", storeB))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignments", hasSize(2)))
                .andReturn();
        mvc.perform(withContext(get("/api/v1/stores/" + storeB), staff, owner.orgId(), null))
                .andExpect(status().isOk());
        mvc.perform(withContext(get("/api/v1/me/context"), staff, null, null))
                .andExpect(jsonPath("$.data[0].stores", hasSize(2)));

        // Duplicate assignment.
        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/roles"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(assignBody("BILLING_OPERATOR", "STORE", storeB))))
                .andExpect(status().isConflict());

        // Revoke the first store: access ends on the next request.
        String assignmentId = null;
        for (JsonNode a : data(assigned).get("assignments")) {
            if (a.get("storeId").asText().equals(owner.storeId().toString())) {
                assignmentId = a.get("id").asText();
            }
        }
        mvc.perform(withContext(delete("/api/v1/users/" + staffId + "/roles/STORE/" + assignmentId), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assignments", hasSize(1)));
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), staff, owner.orgId(), null))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(get("/api/v1/me/context"), staff, null, null))
                .andExpect(jsonPath("$.data[0].stores", hasSize(1)));
    }

    @Test
    void builtInRolesAreListedAndAssignableOnlyAtTheirLevel() throws Exception {
        Owner owner = registerOwner("Role List Pharma");
        mvc.perform(withContext(get("/api/v1/roles"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(5)))
                .andExpect(jsonPath("$.data[0].code", is("OWNER")))
                .andExpect(jsonPath("$.data[0].scopeLevel", is("ORGANIZATION")));

        String email = uniqueEmail("level");
        acceptAsNewUser(invite(owner, email, "BILLING_OPERATOR", "STORE", owner.storeId()));
        UUID staffId = userIdOf(email);
        // A store role at organization level, and an organization role at a store, are refused.
        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/roles"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(assignBody("STORE_MANAGER", "ORGANIZATION", owner.orgId()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("ROLE_SCOPE_MISMATCH")));
        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/roles"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(assignBody("ACCOUNTANT", "STORE", owner.storeId()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("ROLE_SCOPE_MISMATCH")));
        // Roles cannot be edited: there is no create endpoint.
        mvc.perform(withContext(post("/api/v1/roles"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void membersOfOtherTenantsAreInvisibleAndScopesOfOtherTenantsRejected() throws Exception {
        Owner owner = registerOwner("Iso Member Pharma");
        Owner other = registerOwner("Iso Other Pharma");

        mvc.perform(withContext(get("/api/v1/users/" + other.userId()), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isNotFound());
        mvc.perform(withContext(post("/api/v1/users/" + other.userId() + "/suspend"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isNotFound());
        mvc.perform(withContext(get("/api/v1/users"), owner.cookie(), other.orgId(), null))
                .andExpect(status().isForbidden());

        String email = uniqueEmail("iso");
        acceptAsNewUser(invite(owner, email, "BILLING_OPERATOR", "STORE", owner.storeId()));
        UUID staffId = userIdOf(email);
        mvc.perform(withContext(post("/api/v1/users/" + staffId + "/roles"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(assignBody("BILLING_OPERATOR", "STORE", other.storeId()))))
                .andExpect(status().isForbidden());
        Integer leaked = jdbc.queryForObject("SELECT count(*) FROM user_store_roles WHERE user_id = ? AND store_id = ?",
                Integer.class, staffId, other.storeId());
        assertThat(leaked).isZero();
    }

    private Map<String, Object> assignBody(String role, String scopeType, UUID scopeId) {
        Map<String, Object> body = new HashMap<>();
        body.put("roleId", systemRoleId(role));
        body.put("scopeType", scopeType);
        body.put("scopeId", scopeId);
        return body;
    }
}
