package com.finsure.organization;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3: optional features (multiple companies, branches, warehouses) are enforced by the backend. */
class FeatureFlagIT extends AbstractIntegrationTest {

    @Test
    void multipleCompaniesCanBeTurnedOff() throws Exception {
        Owner owner = registerOwner("Single Co Pharma");
        assertThat(feature(owner, "MULTI_COMPANY").get("enabled").asBoolean()).isTrue();
        assertThat(feature(owner, "MULTI_COMPANY").get("overridden").asBoolean()).isFalse();

        toggle(owner, "MULTI_COMPANY", false).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled", is(false))).andExpect(jsonPath("$.data.overridden", is(true)));
        createCompany(owner, "Second Co").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("FEATURE_DISABLED")));
        // Bulk onboarding cannot create a new company either; stores for the existing company still work.
        Map<String, Object> store = Map.of("name", "Onboard Store", "city", "Surat", "stateCode", "24", "warehouseEnabled", false);
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", java.util.List.of(
                                Map.of("newCompany", Map.of("name", "Onboard Co"), "store", store))))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("FEATURE_DISABLED")));
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", java.util.List.of(
                                Map.of("companyId", owner.companyId(), "store", store))))))
                .andExpect(status().isCreated());

        toggle(owner, "MULTI_COMPANY", true).andExpect(status().isOk());
        createCompany(owner, "Second Co").andExpect(status().isCreated());
    }

    @Test
    void branchesCanBeTurnedOff() throws Exception {
        Owner owner = registerOwner("Branch Flag Pharma");
        MvcBranch existing = addBranch(owner, "B1");
        assertThat(existing.status()).isEqualTo(201);
        mvc.perform(withContext(post("/api/v1/stores/" + owner.storeId() + "/branches/" + existing.id() + "/deactivate"),
                owner.cookie(), owner.orgId(), null, null)).andExpect(status().isOk());

        toggle(owner, "BRANCHES", false).andExpect(status().isOk());
        assertThat(addBranch(owner, "B2").status()).isEqualTo(400);
        mvc.perform(withContext(post("/api/v1/stores/" + owner.storeId() + "/branches/" + existing.id() + "/activate"),
                        owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("FEATURE_DISABLED")));
        // Existing branches are kept and still listed.
        JsonNode branches = data(mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId() + "/branches"),
                owner.cookie(), owner.orgId(), null, null)).andExpect(status().isOk()).andReturn());
        assertThat(branches).hasSize(1);

        toggle(owner, "BRANCHES", true).andExpect(status().isOk());
        mvc.perform(withContext(post("/api/v1/stores/" + owner.storeId() + "/branches/" + existing.id() + "/activate"),
                owner.cookie(), owner.orgId(), null, null)).andExpect(status().isOk());
        assertThat(addBranch(owner, "B2").status()).isEqualTo(201);
    }

    @Test
    void warehousesCanBeTurnedOff() throws Exception {
        Owner owner = registerOwner("Warehouse Flag Pharma");
        UUID withWarehouses = createStore(owner, owner.companyId(), "WH Store", true);

        toggle(owner, "WAREHOUSES", false).andExpect(status().isOk());
        createStoreRaw(owner, "WH Store 2", true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("FEATURE_DISABLED")));
        createStoreRaw(owner, "Plain Store", false).andExpect(status().isCreated());
        mvc.perform(withContext(post("/api/v1/stores/" + withWarehouses + "/warehouses"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "W2", "name", "Second"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("FEATURE_DISABLED")));
        // The existing default warehouse stays.
        JsonNode warehouses = data(mvc.perform(withContext(get("/api/v1/stores/" + withWarehouses + "/warehouses"),
                owner.cookie(), owner.orgId(), null, null)).andExpect(status().isOk()).andReturn());
        assertThat(warehouses).hasSize(1);
        assertThat(warehouses.get(0).get("status").asText()).isEqualTo("ACTIVE");

        toggle(owner, "WAREHOUSES", true).andExpect(status().isOk());
        createStoreRaw(owner, "WH Store 2", true).andExpect(status().isCreated());
    }

    @Test
    void featureOfADisabledModuleIsOffAndCannotBeEnabled() throws Exception {
        Owner owner = registerOwner("Feature Module Pharma");
        String code = "ZZ_TEST_FEATURE_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO feature_definitions (module_code, code, name, default_enabled)
                VALUES ('ACCOUNTING', ?, 'Test feature', TRUE)""", code);
        try {
            assertThat(feature(owner, code).get("enabled").asBoolean()).isTrue();
            mvc.perform(put("/api/v1/organizations/" + owner.orgId() + "/modules/ACCOUNTING").cookie(owner.cookie())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                    .andExpect(status().isOk());
            JsonNode f = feature(owner, code);
            assertThat(f.get("enabled").asBoolean()).isFalse();
            assertThat(f.get("moduleEnabled").asBoolean()).isFalse();
            toggle(owner, code, true).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code", is("MODULE_DISABLED")));
        } finally {
            jdbc.update("DELETE FROM organization_features WHERE feature_code = ?", code);
            jdbc.update("DELETE FROM feature_definitions WHERE code = ?", code);
        }
    }

    // ------------------------------------------------------------------ helpers

    private record MvcBranch(int status, String id) {
    }

    private MvcBranch addBranch(Owner owner, String code) throws Exception {
        var result = mvc.perform(withContext(post("/api/v1/stores/" + owner.storeId() + "/branches"), owner.cookie(),
                        owner.orgId(), null, null)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("code", code, "name", "Branch " + code)))).andReturn();
        int status = result.getResponse().getStatus();
        return new MvcBranch(status, status == 201 ? data(result).get("id").asText() : null);
    }

    private ResultActions toggle(Owner owner, String code, boolean enabled) throws Exception {
        return mvc.perform(put("/api/v1/organizations/" + owner.orgId() + "/features/" + code).cookie(owner.cookie())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("enabled", enabled))));
    }

    private JsonNode feature(Owner owner, String code) throws Exception {
        JsonNode list = data(mvc.perform(get("/api/v1/organizations/" + owner.orgId() + "/features").cookie(owner.cookie()))
                .andExpect(status().isOk()).andReturn());
        for (JsonNode f : list) {
            if (code.equals(f.get("code").asText())) {
                return f;
            }
        }
        throw new AssertionError("Feature not listed: " + code);
    }

    private ResultActions createCompany(Owner owner, String name) throws Exception {
        return mvc.perform(withContext(post("/api/v1/companies"), owner.cookie(), owner.orgId(), null, null)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("name", name, "legalName", name + " Pvt Ltd"))));
    }

    private ResultActions createStoreRaw(Owner owner, String name, boolean warehouseEnabled) throws Exception {
        Map<String, Object> store = new HashMap<>();
        store.put("name", name);
        store.put("city", "Surat");
        store.put("stateCode", "24");
        store.put("warehouseEnabled", warehouseEnabled);
        return mvc.perform(withContext(post("/api/v1/stores"), owner.cookie(), owner.orgId(), null, null)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("companyId", owner.companyId(), "store", store))));
    }
}
