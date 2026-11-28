package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spec scenarios 19-20: configuration inheritance and blocked unauthorized changes. */
class ConfigurationIT extends AbstractIntegrationTest {

    @Test
    void inheritanceStoreOverridesCompanyOverridesOrganizationOverridesDefault() throws Exception {
        Owner owner = registerOwner("Config Pharma");
        UUID otherStore = createStore(owner, owner.companyId(), "Config Second", false);
        String key = "billing.invoice_prefix";

        assertEffective(owner, owner.storeId(), key, "INV", null);

        setValue(owner.cookie(), "ORGANIZATION", owner.orgId(), key, "CP");
        assertEffective(owner, owner.storeId(), key, "CP", "ORGANIZATION");

        setValue(owner.cookie(), "COMPANY", owner.companyId(), key, "CPL");
        assertEffective(owner, owner.storeId(), key, "CPL", "COMPANY");

        setValue(owner.cookie(), "STORE", owner.storeId(), key, "S1");
        assertEffective(owner, owner.storeId(), key, "S1", "STORE");
        // The sibling store still inherits from the company.
        assertEffective(owner, otherStore, key, "CPL", "COMPANY");

        mvc.perform(withContext(delete("/api/v1/configurations/STORE/" + owner.storeId() + "/" + key), owner.cookie(),
                owner.orgId(), null, null)).andExpect(status().isOk());
        assertEffective(owner, owner.storeId(), key, "CPL", "COMPANY");

        Integer audits = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE organization_id = ? AND category = 'CONFIGURATION'""",
                Integer.class, owner.orgId());
        assertThat(audits).isEqualTo(4);
    }

    @Test
    void userPreferenceOverridesOnlyUserOverridableKeys() throws Exception {
        Owner owner = registerOwner("Pref Pharma");
        setValue(owner.cookie(), "USER", owner.userId(), "general.date_format", "YYYY-MM-DD");
        assertEffective(owner, null, "general.date_format", "YYYY-MM-DD", "USER");

        mvc.perform(withContext(put("/api/v1/configurations/USER/" + owner.userId() + "/billing.invoice_prefix"),
                        owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", "MINE"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("SCOPE_NOT_ALLOWED")));
    }

    @Test
    void scopeRulesAndValidationAreEnforced() throws Exception {
        Owner owner = registerOwner("Rules Pharma");
        // Security settings are platform-only.
        mvc.perform(withContext(put("/api/v1/configurations/ORGANIZATION/" + owner.orgId() + "/security.session_timeout_minutes"),
                        owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", 600))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("SCOPE_NOT_ALLOWED")));
        // Platform scope requires a platform administrator.
        mvc.perform(withContext(put("/api/v1/configurations/PLATFORM/platform/security.session_timeout_minutes"),
                        owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", 600))))
                .andExpect(status().isForbidden());
        // Type and range validation.
        mvc.perform(withContext(put("/api/v1/configurations/STORE/" + owner.storeId() + "/inventory.expiry_alert_days"),
                        owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", 5000))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_CONFIG_VALUE")));
        mvc.perform(withContext(put("/api/v1/configurations/STORE/" + owner.storeId() + "/billing.print_format"),
                        owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", "LETTER"))))
                .andExpect(status().isBadRequest());
        mvc.perform(withContext(put("/api/v1/configurations/STORE/" + owner.storeId() + "/inventory.negative_stock_allowed"),
                        owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", "yes"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unauthorizedConfigurationChangesAreBlocked() throws Exception {
        Owner owner = registerOwner("Locked Config Pharma");
        UUID tenant = tenantOf(owner.orgId());
        String email = uniqueEmail("counter");
        UUID operator = createUser(email);
        addOrgMember(tenant, owner.orgId(), operator);
        assignStoreRole(tenant, owner.storeId(), operator, "BILLING_OPERATOR");
        Cookie cookie = login(email, PASSWORD);

        mvc.perform(withContext(put("/api/v1/configurations/STORE/" + owner.storeId() + "/inventory.negative_stock_allowed"),
                        cookie, owner.orgId(), null, owner.storeId())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", true))))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(put("/api/v1/configurations/ORGANIZATION/" + owner.orgId() + "/billing.invoice_prefix"),
                        cookie, owner.orgId(), null, owner.storeId())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", "X"))))
                .andExpect(status().isForbidden());
        mvc.perform(withContext(get("/api/v1/configurations/effective"), cookie, owner.orgId(), null, owner.storeId()))
                .andExpect(status().isForbidden());
        // Display preferences remain readable for every member.
        mvc.perform(withContext(get("/api/v1/me/preferences"), cookie, owner.orgId(), null, owner.storeId()))
                .andExpect(status().isOk());

        Boolean stillDefault = jdbc.queryForObject("""
                SELECT NOT EXISTS (SELECT 1 FROM configuration_values WHERE scope_id = ?)""", Boolean.class, owner.storeId());
        assertThat(stillDefault).isTrue();
    }

    private void setValue(Cookie cookie, String scope, UUID scopeId, String key, Object value) throws Exception {
        mvc.perform(put("/api/v1/configurations/" + scope + "/" + scopeId + "/" + key).cookie(cookie)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("value", value))))
                .andExpect(status().isOk());
    }

    private void assertEffective(Owner owner, UUID storeId, String key, String expected, String source) throws Exception {
        MvcResult result = mvc.perform(withContext(get("/api/v1/configurations/effective"), owner.cookie(),
                        owner.orgId(), null, storeId))
                .andExpect(status().isOk()).andReturn();
        for (JsonNode c : data(result)) {
            if (key.equals(c.get("key").asText())) {
                assertThat(c.get("value").asText()).isEqualTo(expected);
                if (source == null) {
                    assertThat(c.get("source").isNull()).isTrue();
                } else {
                    assertThat(c.get("source").asText()).isEqualTo(source);
                }
                return;
            }
        }
        throw new AssertionError("Key not found: " + key);
    }
}
