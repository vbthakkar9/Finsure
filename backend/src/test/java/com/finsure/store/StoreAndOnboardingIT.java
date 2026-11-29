package com.finsure.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashMap;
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

/** Spec scenarios 9-10 (warehouse optional) and multi-store onboarding with plan limits. */
class StoreAndOnboardingIT extends AbstractIntegrationTest {

    @Test
    void registrationCreatesSimpleSingleStoreSetup() throws Exception {
        Owner owner = registerOwner("Single Store Pharma");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM companies WHERE organization_id = ?", Integer.class, owner.orgId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stores WHERE organization_id = ?", Integer.class, owner.orgId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM warehouses w JOIN stores s ON s.id = w.store_id WHERE s.organization_id = ?",
                Integer.class, owner.orgId())).isZero();
        assertThat(jdbc.queryForObject("SELECT code FROM stores WHERE id = ?", String.class, owner.storeId())).isEqualTo("ST001");
        List<String> modules = jdbc.queryForList(
                "SELECT module_code FROM organization_modules WHERE organization_id = ? ORDER BY module_code", String.class, owner.orgId());
        assertThat(modules).containsExactly("ACCOUNTING", "PHARMACY", "PLATFORM");
    }

    @Test
    void warehouseDisabledStoreUsesStoreAsStockLocation() throws Exception {
        Owner owner = registerOwner("No Warehouse Pharma");
        mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId() + "/warehouses"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
        mvc.perform(withContext(post("/api/v1/stores/" + owner.storeId() + "/warehouses"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "WH2", "name", "Back room"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("WAREHOUSE_DISABLED")));
    }

    @Test
    void warehouseEnabledStoreGetsDefaultAndAdditionalWarehouses() throws Exception {
        Owner owner = registerOwner("Warehouse Pharma");
        UUID store = createStore(owner, owner.companyId(), "Warehouse Hub", true);
        mvc.perform(withContext(get("/api/v1/stores/" + store + "/warehouses"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].defaultWarehouse", is(true)));
        mvc.perform(withContext(post("/api/v1/stores/" + store + "/warehouses"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("code", "cold", "name", "Cold storage"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.code", is("COLD")))
                .andExpect(jsonPath("$.data.defaultWarehouse", is(false)));
    }

    @Test
    void enablingWarehouseOnExistingStoreCreatesDefaultWarehouse() throws Exception {
        Owner owner = registerOwner("Toggle Warehouse Pharma");
        MvcResult current = mvc.perform(withContext(get("/api/v1/stores/" + owner.storeId()), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk()).andReturn();
        JsonNode s = data(current);
        Map<String, Object> details = new HashMap<>();
        details.put("name", s.get("name").asText());
        details.put("stateCode", "24");
        details.put("warehouseEnabled", true);
        mvc.perform(withContext(put("/api/v1/stores/" + owner.storeId()), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("store", details, "status", "ACTIVE",
                                "version", s.get("version").asLong()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.warehouseEnabled", is(true)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM warehouses WHERE store_id = ? AND status = 'ACTIVE'",
                Integer.class, owner.storeId())).isEqualTo(1);

        // Stale version is rejected (optimistic locking).
        mvc.perform(withContext(put("/api/v1/stores/" + owner.storeId()), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("store", details, "status", "ACTIVE",
                                "version", s.get("version").asLong()))))
                .andExpect(status().isConflict());
    }

    @Test
    void bulkOnboardingCreatesStoresAcrossCompaniesInOneTransaction() throws Exception {
        Owner owner = registerOwner("Bulk Pharma");
        String pan = randomPan();
        Map<String, Object> newCompany = Map.of("name", "Bulk Pharma Mumbai Pvt Ltd", "businessType", "PRIVATE_LIMITED",
                "gstin", gstin("27", pan));
        List<Map<String, Object>> items = List.of(
                Map.of("companyId", owner.companyId(), "store", Map.of("name", "Bulk Navrangpura", "stateCode", "24")),
                Map.of("newCompany", newCompany, "store", Map.of("name", "Bulk Andheri", "city", "Mumbai")),
                Map.of("newCompany", newCompany, "store", Map.of("name", "Bulk Bandra", "city", "Mumbai", "warehouseEnabled", true)));
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", items))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.stores", hasSize(3)))
                .andExpect(jsonPath("$.data.companiesCreated", is(1)))
                // Stores of the new company inherit its GST registration and state.
                .andExpect(jsonPath("$.data.stores[1].gstin", is(gstin("27", pan))))
                .andExpect(jsonPath("$.data.stores[1].stateCode", is("27")));

        mvc.perform(withContext(get("/api/v1/onboarding/status"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stores", is(4)))
                .andExpect(jsonPath("$.data.companies", is(2)))
                .andExpect(jsonPath("$.data.gstRegistrations", is(1)));
    }

    @Test
    void failedBulkOnboardingRollsBackEverything() throws Exception {
        Owner owner = registerOwner("Rollback Pharma");
        List<Map<String, Object>> items = List.of(
                Map.of("companyId", owner.companyId(), "store", Map.of("name", "Fine store", "code", "DUP1")),
                Map.of("companyId", owner.companyId(), "store", Map.of("name", "Duplicate code", "code", "dup1")));
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", items))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("STORE_CODE_EXISTS")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stores WHERE organization_id = ?", Integer.class, owner.orgId()))
                .isEqualTo(1);
    }

    @Test
    void planStoreLimitIsEnforced() throws Exception {
        Owner owner = registerOwner("Limit Pharma"); // trial plan allows 5 stores
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            items.add(Map.of("companyId", owner.companyId(), "store", Map.of("name", "Limit store " + i)));
        }
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", items))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code", is("PLAN_LIMIT_EXCEEDED")));
    }

    @Test
    void invalidGstinIsRejected() throws Exception {
        Owner owner = registerOwner("Gstin Pharma");
        String good = gstin("24", randomPan());
        String bad = good.substring(0, 14) + (good.charAt(14) == 'A' ? 'B' : 'A');
        mvc.perform(withContext(post("/api/v1/companies/" + owner.companyId() + "/gst-registrations"), owner.cookie(),
                        owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("gstin", bad))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_GSTIN")));
        mvc.perform(withContext(post("/api/v1/companies/" + owner.companyId() + "/gst-registrations"), owner.cookie(),
                        owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("gstin", good))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.stateCode", is("24")))
                .andExpect(jsonPath("$.data.primary", is(true)));
    }

    @Test
    void existingOwnerAccountIsLinkedToASecondTenant() throws Exception {
        Owner owner = registerOwner("Duplicate Email Pharma");
        Map<String, Object> tenant = new HashMap<>();
        tenant.put("businessName", "Second Business");
        tenant.put("ownerEmail", owner.email().toUpperCase());
        tenant.put("ownerFullName", "Ignored Name");
        tenant.put("planId", testPlanId());
        tenant.put("startDate", java.time.LocalDate.now().toString());
        tenant.put("endDate", java.time.LocalDate.now().plusDays(30).toString());
        mvc.perform(post("/api/v1/platform/tenants").cookie(platformAdmin()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(tenant)))
                .andExpect(status().isCreated());
        // Same account, now owner of two organizations; no second user was created.
        Integer users = jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = lower(?)", Integer.class, owner.email());
        assertThat(users).isEqualTo(1);
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.organizations.length()", is(2)));
    }

    @Test
    void ownerCanCreateAndUpdateOrganizationProfile() throws Exception {
        Owner owner = registerOwner("Profile Pharma");
        MvcResult org = mvc.perform(withContext(get("/api/v1/organizations/" + owner.orgId()), owner.cookie(), null, null, null))
                .andExpect(status().isOk()).andReturn();
        long version = data(org).get("version").asLong();
        Map<String, Object> update = new HashMap<>();
        update.put("name", "Profile Pharma Group");
        update.put("addressLine1", "12 CG Road");
        update.put("city", "Ahmedabad");
        update.put("stateCode", "24");
        update.put("pincode", "380009");
        update.put("version", version);
        mvc.perform(withContext(put("/api/v1/organizations/" + owner.orgId()), owner.cookie(), null, null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("Profile Pharma Group")))
                .andExpect(jsonPath("$.data.city", is("Ahmedabad")));
    }
}
