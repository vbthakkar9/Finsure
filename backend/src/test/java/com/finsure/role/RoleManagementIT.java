package com.finsure.role;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 2: custom roles, the permission catalogue, scope rules and escalation guards. */
class RoleManagementIT extends AbstractIntegrationTest {

    @Test
    void customRoleLifecycleAndImmediatePermissionChanges() throws Exception {
        Owner owner = registerOwner("Custom Role Pharma");

        // Catalogue shows grantable scope levels.
        mvc.perform(withContext(get("/api/v1/permissions"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code == 'USER_MANAGE')].scopeLevel", hasItem("ORGANIZATION")))
                .andExpect(jsonPath("$.data[?(@.code == 'STORE_VIEW')].scopeLevel", hasItem("STORE")));

        MvcResult created = mvc.perform(withContext(post("/api/v1/roles"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Counter lead", "scopeLevel", "STORE",
                                "permissions", List.of("STORE_VIEW", "STORE_MANAGE", "DASHBOARD_VIEW")))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code", is("COUNTER_LEAD")))
                .andExpect(jsonPath("$.data.system", is(false)))
                .andReturn();
        JsonNode role = data(created);
        UUID roleId = UUID.fromString(role.get("id").asText());

        // Assign the custom role through an invitation.
        String email = uniqueEmail("lead");
        Map<String, Object> inviteBody = new HashMap<>();
        inviteBody.put("email", email);
        inviteBody.put("roleId", roleId);
        inviteBody.put("scopeType", "STORE");
        inviteBody.put("scopeId", owner.storeId());
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(inviteBody)))
                .andExpect(status().isCreated());
        Cookie lead = acceptAsNewUser(lastEmailToken(email));

        Map<String, Object> storeUpdate = storeUpdateBody(owner);
        mvc.perform(withContext(put("/api/v1/stores/" + owner.storeId()), lead, owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(storeUpdate)))
                .andExpect(status().isOk());

        // Remove STORE_MANAGE from the role: the holder loses it on the next request, no re-login.
        mvc.perform(withContext(put("/api/v1/roles/" + roleId), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Counter lead", "description", "Read only now",
                                "permissions", List.of("STORE_VIEW", "DASHBOARD_VIEW"), "version", role.get("version").asLong()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.permissions", not(hasItem("STORE_MANAGE"))));
        mvc.perform(withContext(put("/api/v1/stores/" + owner.storeId()), lead, owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(storeUpdateBody(owner))))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), lead, owner.orgId(), null, null))
                .andExpect(status().isOk());

        // Deactivated role grants nothing; assigned role cannot be deleted.
        mvc.perform(withContext(post("/api/v1/roles/" + roleId + "/deactivate"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("INACTIVE")));
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), lead, owner.orgId(), null, null))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(delete("/api/v1/roles/" + roleId), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("ROLE_IN_USE")));
        mvc.perform(withContext(post("/api/v1/roles/" + roleId + "/activate"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk());
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), lead, owner.orgId(), null, null))
                .andExpect(status().isOk());

        Integer audited = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE entity_id = ? AND action IN
                ('ROLE_CREATED', 'ROLE_UPDATED', 'ROLE_DEACTIVATED', 'ROLE_ACTIVATED')""", Integer.class, roleId);
        assertThat(audited).isEqualTo(4);
    }

    @Test
    void scopeRulesSystemRolesCloneAndDelete() throws Exception {
        Owner owner = registerOwner("Scope Role Pharma");

        // Organization-level permission in a store role is rejected.
        mvc.perform(withContext(post("/api/v1/roles"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Bad store role", "scopeLevel", "STORE",
                                "permissions", List.of("STORE_VIEW", "USER_MANAGE")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("PERMISSION_SCOPE_MISMATCH")));
        mvc.perform(withContext(post("/api/v1/roles"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Unknown", "scopeLevel", "ORGANIZATION",
                                "permissions", List.of("DOES_NOT_EXIST")))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("UNKNOWN_PERMISSION")));
        // Codes of system roles are reserved.
        mvc.perform(withContext(post("/api/v1/roles"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "OWNER", "name", "Fake owner", "scopeLevel", "STORE",
                                "permissions", List.of("STORE_VIEW")))))
                .andExpect(status().isConflict());

        // System roles are read-only; cloning makes an editable copy.
        UUID storeManager = systemRoleId("STORE_MANAGER");
        mvc.perform(withContext(put("/api/v1/roles/" + storeManager), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Hacked", "permissions", List.of("STORE_VIEW"), "version", 0))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("SYSTEM_ROLE_READ_ONLY")));
        MvcResult clone = mvc.perform(withContext(post("/api/v1/roles/" + storeManager + "/clone"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Senior store manager"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.scopeLevel", is("STORE")))
                .andExpect(jsonPath("$.data.permissions", hasItem("WAREHOUSE_MANAGE")))
                .andReturn();
        UUID cloneId = UUID.fromString(data(clone).get("id").asText());

        // Never-assigned custom roles can be deleted.
        mvc.perform(withContext(delete("/api/v1/roles/" + cloneId), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk());
        mvc.perform(withContext(get("/api/v1/roles/" + cloneId), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminCannotGrantPermissionsTheyDoNotHold() throws Exception {
        Owner owner = registerOwner("Escalation Pharma");
        Cookie admin = orgMemberWithRole(owner, "ORG_ADMIN", "admin");

        // ORG_ADMIN lacks SUBSCRIPTION_MANAGE.
        mvc.perform(withContext(post("/api/v1/roles"), admin, owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Billing boss", "scopeLevel", "ORGANIZATION",
                                "permissions", List.of("ORG_VIEW", "SUBSCRIPTION_MANAGE")))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code", is("PRIVILEGE_ESCALATION")));
        // Cloning OWNER would copy SUBSCRIPTION_MANAGE.
        mvc.perform(withContext(post("/api/v1/roles/" + systemRoleId("OWNER") + "/clone"), admin, owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Owner copy"))))
                .andExpect(status().isForbidden());
        // Within their permissions it works.
        mvc.perform(withContext(post("/api/v1/roles"), admin, owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Auditor", "scopeLevel", "COMPANY",
                                "permissions", List.of("COMPANY_VIEW", "AUDIT_VIEW", "STORE_VIEW")))))
                .andExpect(status().isCreated());

        // Store manager has no ROLE_VIEW / ROLE_MANAGE.
        String email = uniqueEmail("sm");
        UUID sm = createUser(email);
        UUID tenant = tenantOf(owner.orgId());
        addOrgMember(tenant, owner.orgId(), sm);
        assignStoreRole(tenant, owner.storeId(), sm, "STORE_MANAGER");
        Cookie smCookie = login(email, PASSWORD);
        mvc.perform(withContext(get("/api/v1/roles"), smCookie, owner.orgId(), null, null))
                .andExpect(status().isForbidden());
    }

    @Test
    void customRolesAreIsolatedPerOrganization() throws Exception {
        Owner owner = registerOwner("Role Iso Pharma");
        Owner other = registerOwner("Role Iso Other Pharma");
        MvcResult created = mvc.perform(withContext(post("/api/v1/roles"), other.cookie(), other.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("name", "Their role", "scopeLevel", "STORE",
                                "permissions", List.of("STORE_VIEW")))))
                .andExpect(status().isCreated()).andReturn();
        UUID theirRole = UUID.fromString(data(created).get("id").asText());

        mvc.perform(withContext(get("/api/v1/roles/" + theirRole), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isNotFound());
        mvc.perform(withContext(post("/api/v1/roles/" + theirRole + "/deactivate"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isNotFound());
        MvcResult list = mvc.perform(withContext(get("/api/v1/roles"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk()).andReturn();
        for (JsonNode r : data(list)) {
            assertThat(r.get("id").asText()).isNotEqualTo(theirRole.toString());
        }
        // Their role cannot be used in our invitations.
        Map<String, Object> body = new HashMap<>();
        body.put("email", uniqueEmail("x"));
        body.put("roleId", theirRole);
        body.put("scopeType", "STORE");
        body.put("scopeId", owner.storeId());
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isNotFound());
    }

    private Map<String, Object> storeUpdateBody(Owner owner) throws Exception {
        JsonNode store = data(mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), owner.cookie(), owner.orgId(), null, null))
                .andReturn());
        Map<String, Object> details = new HashMap<>();
        details.put("name", store.get("name").asText());
        details.put("city", "Vadodara");
        details.put("stateCode", "24");
        details.put("warehouseEnabled", false);
        return Map.of("store", details, "status", "ACTIVE", "version", store.get("version").asLong());
    }
}
