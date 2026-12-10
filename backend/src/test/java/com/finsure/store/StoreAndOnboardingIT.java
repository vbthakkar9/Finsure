package com.finsure.store;

import com.finsure.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Organization (business and legal entity), stores with their own GSTINs and multi-store onboarding. */
class StoreAndOnboardingIT extends AbstractIntegrationTest {

    @Test
    void tenantCreationGivesOneOrganizationWithOneStore() throws Exception {
        Owner owner = registerOwner("Single Store Pharma");
        UUID tenant = tenantOf(owner.orgId());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM organizations WHERE tenant_id = ?", Integer.class, tenant)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stores WHERE organization_id = ?", Integer.class, owner.orgId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT code FROM stores WHERE id = ?", String.class, owner.storeId())).isEqualTo("ST001");
        List<String> modules = jdbc.queryForList(
                "SELECT module_code FROM organization_modules WHERE organization_id = ? ORDER BY module_code", String.class, owner.orgId());
        assertThat(modules).containsExactly("ACCOUNTING", "PHARMACY", "PLATFORM");
        // A second organization in the same tenant is impossible (one business per tenant).
        UUID ownerId = owner.userId();
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO organizations (tenant_id, name, owner_user_id) VALUES (?, 'Second', ?)", tenant, ownerId))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void eachStoreCarriesItsOwnGstin() throws Exception {
        Owner owner = registerOwner("Gstin Pharma");
        String alpha = gstin("24", randomPan());
        String beta = gstin("24", randomPan());

        // The GSTIN sets the store's state; the legal name is the GSTIN holder's.
        createStoreRaw(owner, Map.of("name", "Navrangpura", "gstScheme", "REGULAR", "gstin", alpha.toLowerCase(),
                        "gstLegalName", "Alpha Pharma LLP"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.gstin", is(alpha)))
                .andExpect(jsonPath("$.data.gstLegalName", is("Alpha Pharma LLP")))
                .andExpect(jsonPath("$.data.stateCode", is("24")))
                .andExpect(jsonPath("$.data.gstScheme", is("REGULAR")));
        // Another PAN in the same state is fine.
        createStoreRaw(owner, Map.of("name", "Maninagar", "stateCode", "24", "gstin", beta))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.gstin", is(beta)))
                .andExpect(jsonPath("$.data.gstLegalName", nullValue()))
                .andExpect(jsonPath("$.data.gstScheme", is("REGULAR")));
        // Several stores may share a GSTIN, each with its own scheme.
        createStoreRaw(owner, Map.of("name", "Satellite", "gstScheme", "COMPOSITION", "gstin", alpha))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.gstScheme", is("COMPOSITION")));

        // Refused, nothing created.
        createStoreRaw(owner, Map.of("name", "Mysuru", "stateCode", "29", "gstScheme", "REGULAR"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("GSTIN_REQUIRED")));
        createStoreRaw(owner, Map.of("name", "Rajkot", "gstScheme", "UNREGISTERED", "gstin", alpha))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("GSTIN_NOT_ALLOWED")));
        String bad = alpha.substring(0, 14) + (alpha.charAt(14) == 'A' ? 'B' : 'A');
        createStoreRaw(owner, Map.of("name", "Typo", "gstin", bad))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_GSTIN")));
        createStoreRaw(owner, Map.of("name", "Mismatch", "stateCode", "27", "gstin", alpha))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("STATE_GSTIN_MISMATCH")));
        createStoreRaw(owner, Map.of("name", "Bad", "gstScheme", "EXEMPT"))
                .andExpect(status().isBadRequest());

        // No scheme and no GSTIN: unregistered. Last, as the 5th store (the test plan's limit).
        createStoreRaw(owner, Map.of("name", "Bengaluru", "stateCode", "29"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.gstin", nullValue()))
                .andExpect(jsonPath("$.data.gstScheme", is("UNREGISTERED")));
        // The organization has no GST registrations of its own any more.
        mvc.perform(get("/api/v1/organizations/" + owner.orgId() + "/gst-registrations").cookie(owner.cookie()))
                .andExpect(status().is4xxClientError());
    }

    /** V15 re-keys GSTIN invoice series in SQL; it must give the id SalesSupport derives in Java. */
    @Test
    void migrationGstinSeriesKeyMatchesJava() {
        String gstin = gstin("24", randomPan());
        UUID sql = jdbc.queryForObject("""
                SELECT overlay(overlay(h PLACING '3' FROM 13 FOR 1)
                               PLACING substr('89ab', ((('x' || substr(h, 17, 1))::bit(4)::int) & 3) + 1, 1) FROM 17 FOR 1)::uuid
                  FROM (SELECT md5(?) AS h) x""", UUID.class, gstin);
        assertThat(sql).isEqualTo(UUID.nameUUIDFromBytes(gstin.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void tenantCreationPutsTheGstinOnTheFirstStore() throws Exception {
        Owner owner = registerOwner("Gstin Tenant Pharma", true);
        assertThat(jdbc.queryForObject("SELECT gst_scheme FROM stores WHERE id = ?", String.class, owner.storeId()))
                .isEqualTo("REGULAR");
        assertThat(jdbc.queryForObject("SELECT gstin FROM stores WHERE id = ?", String.class, owner.storeId()))
                .startsWith("24");
        Owner plain = registerOwner("No Gstin Tenant Pharma");
        assertThat(jdbc.queryForObject("SELECT gst_scheme FROM stores WHERE id = ?", String.class, plain.storeId()))
                .isEqualTo("UNREGISTERED");
    }

    @Test
    void bulkOnboardingCreatesStoresInOneTransaction() throws Exception {
        Owner owner = registerOwner("Bulk Pharma");
        List<Map<String, Object>> items = List.of(
                Map.of("name", "Bulk Navrangpura", "stateCode", "24"),
                Map.of("name", "Bulk Andheri", "city", "Mumbai", "stateCode", "27"));
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", items))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.stores", hasSize(2)));
        mvc.perform(withContext(get("/api/v1/onboarding/status"), owner.cookie(), owner.orgId(), null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stores", is(3)));
    }

    @Test
    void failedBulkOnboardingRollsBackEverything() throws Exception {
        Owner owner = registerOwner("Rollback Pharma");
        List<Map<String, Object>> items = List.of(
                Map.of("name", "Fine store", "code", "DUP1"),
                Map.of("name", "Duplicate code", "code", "dup1"));
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", items))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("STORE_CODE_EXISTS")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stores WHERE organization_id = ?", Integer.class, owner.orgId()))
                .isEqualTo(1);
    }

    @Test
    void planStoreLimitIsEnforced() throws Exception {
        Owner owner = registerOwner("Limit Pharma"); // the test plan allows 5 stores
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            items.add(Map.of("name", "Limit store " + i));
        }
        mvc.perform(withContext(post("/api/v1/onboarding/stores"), owner.cookie(), owner.orgId(), null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("stores", items))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code", is("PLAN_LIMIT_EXCEEDED")));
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
        // Same account, now owner of two businesses; no second user was created.
        Integer users = jdbc.queryForObject("SELECT count(*) FROM users WHERE lower(email) = lower(?)", Integer.class, owner.email());
        assertThat(users).isEqualTo(1);
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.organizations.length()", is(2)));
    }

    @Test
    void ownerUpdatesProfileAndLegalDetails() throws Exception {
        Owner owner = registerOwner("Profile Pharma");
        MvcResult org = mvc.perform(withContext(get("/api/v1/organizations/" + owner.orgId()), owner.cookie(), null, null))
                .andExpect(status().isOk()).andReturn();
        long version = data(org).get("version").asLong();
        String pan = randomPan();
        Map<String, Object> update = new HashMap<>();
        update.put("name", "Profile Pharma Group");
        update.put("legalName", "Profile Pharma Private Limited");
        update.put("pan", pan);
        update.put("businessType", "PRIVATE_LIMITED");
        update.put("addressLine1", "12 CG Road");
        update.put("city", "Ahmedabad");
        update.put("stateCode", "24");
        update.put("pincode", "380009");
        update.put("invoiceTerms", "Goods once sold will not be taken back.");
        update.put("version", version);
        mvc.perform(withContext(put("/api/v1/organizations/" + owner.orgId()), owner.cookie(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("Profile Pharma Group")))
                .andExpect(jsonPath("$.data.legalName", is("Profile Pharma Private Limited")))
                .andExpect(jsonPath("$.data.pan", is(pan)))
                .andExpect(jsonPath("$.data.invoiceTerms", is("Goods once sold will not be taken back.")));
    }

    private ResultActions createStoreRaw(Owner owner, Map<String, Object> store) throws Exception {
        return mvc.perform(withContext(post("/api/v1/stores"), owner.cookie(), owner.orgId(), null)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(store)));
    }
}
