package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3: configuration administration (explicit levels, inheritance chain, history, conflicts, audit switch). */
class ConfigurationAdminIT extends AbstractIntegrationTest {

    private static final String PREFIX = "billing.invoice_prefix";

    @Test
    void explicitLevelViewChainAndHistory() throws Exception {
        Owner owner = registerOwner("Admin View Pharma");
        UUID storeB = createStore(owner, owner.companyId(), "Admin View B", false);

        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "ORG", -1L).andExpect(status().isOk());
        set(owner.cookie(), "STORE", storeB, PREFIX, "SB", -1L).andExpect(status().isOk());

        // Store B is configured while no store is selected (no context headers at all).
        JsonNode b = item(view(owner.cookie(), "STORE", storeB), PREFIX);
        assertThat(b.get("value").asText()).isEqualTo("SB");
        assertThat(b.get("source").asText()).isEqualTo("STORE");
        assertThat(b.get("overriddenHere").asBoolean()).isTrue();
        assertThat(b.get("version").asLong()).isZero();
        assertThat(b.get("canEdit").asBoolean()).isTrue();

        JsonNode main = item(view(owner.cookie(), "STORE", owner.storeId()), PREFIX);
        assertThat(main.get("value").asText()).isEqualTo("ORG");
        assertThat(main.get("source").asText()).isEqualTo("ORGANIZATION");
        assertThat(main.get("overriddenHere").asBoolean()).isFalse();
        assertThat(main.get("version").isNull()).isTrue();

        // Inheritance chain at store B: platform → organization → company → store, store wins.
        JsonNode chain = data(mvc.perform(get("/api/v1/configurations/keys/" + PREFIX + "/chain")
                        .param("scope", "STORE").param("scopeId", storeB.toString()).cookie(owner.cookie()))
                .andExpect(status().isOk()).andReturn());
        assertThat(chain.get("winner").asText()).isEqualTo("STORE");
        assertThat(chain.get("effectiveValue").asText()).isEqualTo("SB");
        assertThat(chain.get("levels")).hasSize(4);
        assertThat(chain.get("levels").get(0).get("scope").asText()).isEqualTo("PLATFORM");
        JsonNode orgLevel = chain.get("levels").get(1);
        assertThat(orgLevel.get("value").asText()).isEqualTo("ORG");
        assertThat(orgLevel.get("updatedBy").asText()).isEqualTo("Owner of Admin View Pharma");
        assertThat(orgLevel.get("winner").asBoolean()).isFalse();
        assertThat(chain.get("levels").get(3).get("scopeName").asText()).isEqualTo("Admin View B");

        // History of the key across the chain, and of one level only.
        assertThat(history(owner.cookie(), "STORE", storeB, PREFIX)).hasSize(2);
        JsonNode orgOnly = history(owner.cookie(), "ORGANIZATION", owner.orgId(), null);
        assertThat(orgOnly).hasSize(1);
        assertThat(orgOnly.get(0).get("actorName").asText()).isEqualTo("Owner of Admin View Pharma");
        assertThat(orgOnly.get(0).get("after").asText()).isEqualTo("ORG");

        // Removing the store override: the organization value applies again.
        mvc.perform(delete("/api/v1/configurations/STORE/" + storeB + "/" + PREFIX).param("expectedVersion", "0")
                .cookie(owner.cookie())).andExpect(status().isOk());
        assertThat(item(view(owner.cookie(), "STORE", storeB), PREFIX).get("source").asText()).isEqualTo("ORGANIZATION");
        JsonNode all = history(owner.cookie(), "STORE", storeB, PREFIX);
        assertThat(all).hasSize(3);
        assertThat(all.get(0).get("action").asText()).isEqualTo("CONFIG_REMOVE");
        assertThat(all.get(0).get("before").asText()).isEqualTo("SB");
    }

    @Test
    void concurrentChangesAreRejected() throws Exception {
        Owner owner = registerOwner("Conflict Pharma");
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "A", -1L).andExpect(status().isOk());
        // Someone else created the override in the meantime.
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "B", -1L)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("CONFIG_CONFLICT")));
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "B", 0L).andExpect(status().isOk());
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "C", 0L).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/configurations/ORGANIZATION/" + owner.orgId() + "/" + PREFIX)
                        .param("expectedVersion", "0").cookie(owner.cookie()))
                .andExpect(status().isConflict());
        // Without expectedVersion the last write wins (backwards compatible).
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "D", null).andExpect(status().isOk());
        assertThat(item(view(owner.cookie(), "ORGANIZATION", owner.orgId()), PREFIX).get("value").asText()).isEqualTo("D");
    }

    @Test
    void levelsAreAuthorizedAndIsolated() throws Exception {
        Owner owner = registerOwner("Level Auth Pharma");
        Owner other = registerOwner("Level Auth Other");
        UUID tenant = tenantOf(owner.orgId());

        // Another tenant cannot view this tenant's store, company or organization.
        mvc.perform(get("/api/v1/configurations/view").param("scope", "STORE").param("scopeId", owner.storeId().toString())
                .cookie(other.cookie())).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/configurations/view").param("scope", "COMPANY").param("scopeId", owner.companyId().toString())
                .cookie(other.cookie())).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/configurations/history").param("scope", "ORGANIZATION")
                .param("scopeId", owner.orgId().toString()).cookie(other.cookie())).andExpect(status().isForbidden());

        // A store manager configures their store but cannot see organization-level administration.
        String managerEmail = uniqueEmail("cfg-manager");
        UUID manager = createUser(managerEmail);
        addOrgMember(tenant, owner.orgId(), manager);
        assignStoreRole(tenant, owner.storeId(), manager, "STORE_MANAGER");
        Cookie managerCookie = login(managerEmail, PASSWORD);
        JsonNode managed = item(view(managerCookie, "STORE", owner.storeId()), PREFIX);
        assertThat(managed.get("canEdit").asBoolean()).isTrue();
        mvc.perform(get("/api/v1/configurations/view").param("scope", "ORGANIZATION")
                .param("scopeId", owner.orgId().toString()).cookie(managerCookie)).andExpect(status().isForbidden());
        set(managerCookie, "ORGANIZATION", owner.orgId(), PREFIX, "NOPE", -1L).andExpect(status().isForbidden());

        // A billing operator has no configuration access at all.
        String operatorEmail = uniqueEmail("cfg-operator");
        UUID operator = createUser(operatorEmail);
        addOrgMember(tenant, owner.orgId(), operator);
        assignStoreRole(tenant, owner.storeId(), operator, "BILLING_OPERATOR");
        Cookie operatorCookie = login(operatorEmail, PASSWORD);
        mvc.perform(get("/api/v1/configurations/view").param("scope", "STORE").param("scopeId", owner.storeId().toString())
                .cookie(operatorCookie)).andExpect(status().isForbidden());

        // Platform level: owners are refused, platform administrators see platform defaults.
        mvc.perform(get("/api/v1/configurations/view").param("scope", "PLATFORM").cookie(owner.cookie()))
                .andExpect(status().isForbidden());
        String adminEmail = uniqueEmail("platform-admin");
        UUID admin = createUser(adminEmail);
        jdbc.update("UPDATE users SET is_platform_admin = TRUE WHERE id = ?", admin);
        Cookie adminCookie = login(adminEmail, PASSWORD);
        JsonNode platform = data(mvc.perform(get("/api/v1/configurations/view").param("scope", "PLATFORM").cookie(adminCookie))
                .andExpect(status().isOk()).andReturn());
        assertThat(platform.get("scope").asText()).isEqualTo("PLATFORM");
        JsonNode timeout = item(platform, "security.session_timeout_minutes");
        assertThat(timeout.get("settableHere").asBoolean()).isTrue();
        assertThat(timeout.get("canEdit").asBoolean()).isTrue();
        // Personal preferences are not part of the administration view.
        mvc.perform(get("/api/v1/configurations/view").param("scope", "USER").param("scopeId", owner.userId().toString())
                .cookie(owner.cookie())).andExpect(status().isBadRequest());
    }

    @Test
    void auditSwitchControlsNonSensitiveSettingsOnly() throws Exception {
        Owner owner = registerOwner("Audit Switch Pharma");
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "A1", null).andExpect(status().isOk());
        assertThat(auditCount(owner.orgId(), PREFIX)).isEqualTo(1);

        // Turning auditing off is itself a sensitive change and is recorded.
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), "audit.configuration_changes_enabled", false, null)
                .andExpect(status().isOk());
        assertThat(auditCount(owner.orgId(), "audit.configuration_changes_enabled")).isEqualTo(1);

        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "A2", null).andExpect(status().isOk());
        set(owner.cookie(), "STORE", owner.storeId(), PREFIX, "S1", null).andExpect(status().isOk());
        assertThat(auditCount(owner.orgId(), PREFIX)).isEqualTo(1);

        set(owner.cookie(), "ORGANIZATION", owner.orgId(), "audit.configuration_changes_enabled", true, null)
                .andExpect(status().isOk());
        assertThat(auditCount(owner.orgId(), "audit.configuration_changes_enabled")).isEqualTo(2);
        set(owner.cookie(), "ORGANIZATION", owner.orgId(), PREFIX, "A3", null).andExpect(status().isOk());
        assertThat(auditCount(owner.orgId(), PREFIX)).isEqualTo(2);
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions set(Cookie cookie, String scope, UUID scopeId, String key, Object value, Long expectedVersion)
            throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("value", value);
        body.put("expectedVersion", expectedVersion);
        return mvc.perform(put("/api/v1/configurations/" + scope + "/" + scopeId + "/" + key).cookie(cookie)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private JsonNode view(Cookie cookie, String scope, UUID scopeId) throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/configurations/view").param("scope", scope)
                        .param("scopeId", scopeId.toString()).cookie(cookie))
                .andExpect(status().isOk()).andReturn();
        return data(result);
    }

    private JsonNode history(Cookie cookie, String scope, UUID scopeId, String key) throws Exception {
        var request = get("/api/v1/configurations/history").param("scope", scope).param("scopeId", scopeId.toString())
                .cookie(cookie);
        if (key != null) {
            request.param("key", key);
        }
        return data(mvc.perform(request).andExpect(status().isOk()).andReturn());
    }

    private static JsonNode item(JsonNode view, String key) {
        for (JsonNode i : view.get("items")) {
            if (key.equals(i.get("key").asText())) {
                return i;
            }
        }
        throw new AssertionError("Key not in view: " + key);
    }

    private int auditCount(UUID orgId, String key) {
        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE organization_id = ? AND category = 'CONFIGURATION'
                  AND entity_type = 'configuration_value' AND details->>'key' = ?""", Integer.class, orgId, key);
        return n == null ? 0 : n;
    }
}
