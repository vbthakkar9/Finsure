package com.finsure.invitation;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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

/** Phase 2: invitations (create, preview, accept, resend, cancel, limits, isolation). */
class InvitationIT extends AbstractIntegrationTest {

    @Test
    void newUserAcceptsStoreInvitationAndSeesOnlyThatStore() throws Exception {
        Owner owner = registerOwner("Invite Pharma");
        UUID storeB = createStore(owner, owner.companyId(), "Invite B", false);
        String email = uniqueEmail("operator");

        String token = invite(owner, email, "BILLING_OPERATOR", "STORE", owner.storeId());
        // Only the hash is stored.
        Integer plain = jdbc.queryForObject("SELECT count(*) FROM organization_invitations WHERE token_hash = ?", Integer.class, token);
        assertThat(plain).isZero();

        mvc.perform(post("/api/v1/invitations/preview").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email", is(email)))
                .andExpect(jsonPath("$.data.organizationName", is("Invite Pharma")))
                .andExpect(jsonPath("$.data.existingAccount", is(false)))
                .andExpect(jsonPath("$.data.scopeType", is("STORE")));

        Cookie cookie = acceptAsNewUser(token);

        MvcResult stores = mvc.perform(withContext(get("/api/v1/stores"), cookie, owner.orgId(), null, null))
                .andExpect(status().isOk()).andReturn();
        List<String> ids = new ArrayList<>();
        data(stores).forEach(n -> ids.add(n.get("id").asText()));
        assertThat(ids).containsExactly(owner.storeId().toString());
        mvc.perform(withContext(get("/api/v1/stores/" + storeB), cookie, owner.orgId(), null, null))
                .andExpect(status().isForbidden());

        // The token is single use.
        mvc.perform(post("/api/v1/invitations/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "fullName", "X", "password", PASSWORD))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_INVITATION")));

        mvc.perform(withContext(get("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status", is("ACCEPTED")));
        Integer audited = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE organization_id = ? AND action IN ('INVITATION_CREATED', 'INVITATION_ACCEPTED')""",
                Integer.class, owner.orgId());
        assertThat(audited).isEqualTo(2);
    }

    @Test
    void existingUserAcceptsWithTheirPasswordAndJoinsSecondOrganization() throws Exception {
        Owner first = registerOwner("First Org Pharma");
        Owner second = registerOwner("Second Org Pharma");

        String token = invite(second, first.email(), "ORG_ADMIN", "ORGANIZATION", null);
        mvc.perform(post("/api/v1/invitations/preview").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token))))
                .andExpect(jsonPath("$.data.existingAccount", is(true)));

        // Wrong password: rejected, invitation stays pending.
        mvc.perform(post("/api/v1/invitations/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", "Wrong1234"))))
                .andExpect(status().isUnauthorized());

        MvcResult accepted = mvc.perform(post("/api/v1/invitations/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.organizations", hasSize(2)))
                .andReturn();
        Cookie cookie = sessionCookie(accepted);
        mvc.perform(withContext(get("/api/v1/users"), cookie, second.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalItems", is(2)));
    }

    @Test
    void invitationRulesDuplicatesMembersScopeAndExpiry() throws Exception {
        Owner owner = registerOwner("Rules Pharma");
        String email = uniqueEmail("dup");
        invite(owner, email, "STORE_MANAGER", "STORE", owner.storeId());

        // Duplicate pending invitation.
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inviteBody(email, "STORE_MANAGER", "STORE", owner.storeId()))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("INVITATION_PENDING")));

        // Existing member.
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inviteBody(owner.email(), "ORG_ADMIN", "ORGANIZATION", null))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("ALREADY_MEMBER")));

        // Role level must match the scope.
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inviteBody(uniqueEmail("x"), "STORE_MANAGER", "ORGANIZATION", null))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("ROLE_SCOPE_MISMATCH")));

        // Expired tokens are rejected; resend issues a new working token.
        String expiring = uniqueEmail("expired");
        String oldToken = invite(owner, expiring, "BILLING_OPERATOR", "STORE", owner.storeId());
        jdbc.update("UPDATE organization_invitations SET expires_at = now() - interval '1 minute' WHERE lower(email) = ?", expiring);
        mvc.perform(post("/api/v1/invitations/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", oldToken, "fullName", "E", "password", PASSWORD))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_INVITATION")));
        UUID id = jdbc.queryForObject("SELECT id FROM organization_invitations WHERE lower(email) = ?", UUID.class, expiring);
        mvc.perform(withContext(post("/api/v1/invitations/" + id + "/resend"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("PENDING")));
        String newToken = lastEmailToken(expiring);
        assertThat(newToken).isNotEqualTo(oldToken);
        acceptAsNewUser(newToken);

        // Cancelled invitations cannot be accepted.
        String cancelled = uniqueEmail("cancel");
        String cancelToken = invite(owner, cancelled, "BILLING_OPERATOR", "STORE", owner.storeId());
        UUID cancelId = jdbc.queryForObject("SELECT id FROM organization_invitations WHERE lower(email) = ?", UUID.class, cancelled);
        mvc.perform(withContext(delete("/api/v1/invitations/" + cancelId), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/invitations/preview").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", cancelToken))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void userLimitCountsPendingInvitations() throws Exception {
        Owner owner = registerOwner("Seat Pharma");
        UUID tenant = tenantOf(owner.orgId());
        // Plan allows 15 users; the owner holds one seat. Lower the limit for this tenant to 3.
        jdbc.update("UPDATE tenant_subscriptions SET override_max_users = 3 WHERE tenant_id = ?", tenant);
        invite(owner, uniqueEmail("seat1"), "BILLING_OPERATOR", "STORE", owner.storeId());
        invite(owner, uniqueEmail("seat2"), "BILLING_OPERATOR", "STORE", owner.storeId());
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inviteBody(uniqueEmail("seat3"), "BILLING_OPERATOR", "STORE", owner.storeId()))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code", is("PLAN_LIMIT_EXCEEDED")));
    }

    @Test
    void invitationsRequireUserManageAndRespectEscalationAndTenantIsolation() throws Exception {
        Owner owner = registerOwner("Guard Pharma");
        Owner other = registerOwner("Other Guard Pharma");

        // A billing operator cannot invite.
        String opEmail = uniqueEmail("op");
        UUID op = createUser(opEmail);
        UUID tenant = tenantOf(owner.orgId());
        addOrgMember(tenant, owner.orgId(), op);
        assignStoreRole(tenant, owner.storeId(), op, "BILLING_OPERATOR");
        Cookie opCookie = login(opEmail, PASSWORD);
        mvc.perform(withContext(post("/api/v1/invitations"), opCookie, owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inviteBody(uniqueEmail("y"), "BILLING_OPERATOR", "STORE", owner.storeId()))))
                .andExpect(status().isForbidden());

        // An org admin cannot invite an owner (OWNER role and SUBSCRIPTION_MANAGE they do not hold).
        Cookie admin = orgMemberWithRole(owner, "ORG_ADMIN", "admin");
        mvc.perform(withContext(post("/api/v1/invitations"), admin, owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inviteBody(uniqueEmail("z"), "OWNER", "ORGANIZATION", null))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code", is("PRIVILEGE_ESCALATION")));

        // A store of another tenant cannot be the invitation scope.
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(inviteBody(uniqueEmail("w"), "BILLING_OPERATOR", "STORE", other.storeId()))))
                .andExpect(status().isForbidden());

        // Invitations of another organization are invisible and cannot be cancelled.
        invite(other, uniqueEmail("theirs"), "BILLING_OPERATOR", "STORE", other.storeId());
        UUID theirs = jdbc.queryForObject("SELECT id FROM organization_invitations WHERE organization_id = ?", UUID.class, other.orgId());
        mvc.perform(withContext(delete("/api/v1/invitations/" + theirs), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isNotFound());
        mvc.perform(withContext(post("/api/v1/invitations/" + theirs + "/resend"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isNotFound());
        // Forged organization header.
        mvc.perform(withContext(get("/api/v1/invitations"), owner.cookie(), other.orgId(), null, null))
                .andExpect(status().isForbidden());
        MvcResult list = mvc.perform(withContext(get("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk()).andReturn();
        for (JsonNode n : data(list)) {
            assertThat(n.get("id").asText()).isNotEqualTo(theirs.toString());
        }
    }

    private Map<String, Object> inviteBody(String email, String role, String scopeType, UUID scopeId) {
        Map<String, Object> body = new HashMap<>();
        body.put("email", email);
        body.put("roleId", systemRoleId(role));
        body.put("scopeType", scopeType);
        body.put("scopeId", scopeId);
        return body;
    }
}
