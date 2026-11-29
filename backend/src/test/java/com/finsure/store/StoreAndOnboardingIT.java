package com.finsure.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.common.validation.IndianTaxIds;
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

/** Organization (business and legal entity), its GST registrations, stores and multi-store onboarding. */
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
    void gstRegistrationsShareThePanAndAreOnePerState() throws Exception {
        Owner owner = registerOwner("Gstin Pharma");
        String pan = randomPan();
        String gujarat = gstin("24", pan);
        String bad = gujarat.substring(0, 14) + (gujarat.charAt(14) == 'A' ? 'B' : 'A');
        addGst(owner, bad).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_GSTIN")));
        addGst(owner, gujarat).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.stateCode", is("24")))
                .andExpect(jsonPath("$.data.primary", is(true)));
        // The first GSTIN fixes the organization's PAN.
        mvc.perform(get("/api/v1/organizations/" + owner.orgId()).cookie(owner.cookie()))
                .andExpect(jsonPath("$.data.pan", is(pan)));
        // Another PAN is refused.
        addGst(owner, gstin("27", randomPan())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("PAN_GSTIN_MISMATCH")));
        // A second active registration in the same state is refused.
        String secondGujarat = "24" + pan + "2Z";
        secondGujarat += IndianTaxIds.gstinCheckDigit(secondGujarat);
        addGst(owner, secondGujarat).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code", is("GST_STATE_EXISTS")));
        String maharashtra = gstin("27", pan);
        addGst(owner, maharashtra).andExpect(status().isCreated()).andExpect(jsonPath("$.data.primary", is(false)));
        // A GSTIN is registered once across all tenants.
        Owner other = registerOwner("Gstin Other");
        addGst(other, maharashtra).andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("GSTIN_EXISTS")));

        // Make Maharashtra primary: exactly one primary remains.
        JsonNode list = data(mvc.perform(get("/api/v1/organizations/" + owner.orgId() + "/gst-registrations")
                .cookie(owner.cookie())).andExpect(status().isOk()).andReturn());
        assertThat(list).hasSize(2);
        String mhId = null;
        for (JsonNode g : list) {
            if ("27".equals(g.get("stateCode").asText())) {
                mhId = g.get("id").asText();
            }
        }
        mvc.perform(post("/api/v1/organizations/" + owner.orgId() + "/gst-registrations/" + mhId + "/make-primary")
                        .cookie(owner.cookie()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.primary", is(true)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM organization_gst_registrations WHERE organization_id = ? AND is_primary",
                Integer.class, owner.orgId())).isEqualTo(1);
    }

    @Test
    void storesUseTheGstRegistrationOfTheirState() throws Exception {
        Owner owner = registerOwner("State Pharma");
        String pan = randomPan();
        String gujaratId = data(addGst(owner, gstin("24", pan)).andExpect(status().isCreated()).andReturn()).get("id").asText();
        addGst(owner, gstin("27", pan)).andExpect(status().isCreated());

        // State given: the registration of that state is used.
        createStoreRaw(owner, Map.of("name", "Andheri", "stateCode", "27"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.gstin", is(gstin("27", pan))));
        // A state without registration: the store has no GSTIN.
        createStoreRaw(owner, Map.of("name", "Bengaluru", "stateCode", "29"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.gstin", nullValue()));
        // Explicit registration of another state is refused.
        createStoreRaw(owner, Map.of("name", "Mismatch", "stateCode", "27", "gstRegistrationId", gujaratId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("STATE_GSTIN_MISMATCH")));
        // Another organization's registration is refused.
        Owner other = registerOwner("State Other");
        createStoreRaw(other, Map.of("name", "Foreign", "gstRegistrationId", gujaratId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_GST_REGISTRATION")));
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
                .andExpect(jsonPath("$.data.stores", is(3)))
                .andExpect(jsonPath("$.data.gstRegistrations", is(0)));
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
        // A GSTIN of another PAN is refused afterwards.
        addGst(owner, gstin("24", randomPan())).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("PAN_GSTIN_MISMATCH")));
    }

    private ResultActions addGst(Owner owner, String gstin) throws Exception {
        return mvc.perform(post("/api/v1/organizations/" + owner.orgId() + "/gst-registrations").cookie(owner.cookie())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("gstin", gstin))));
    }

    private ResultActions createStoreRaw(Owner owner, Map<String, Object> store) throws Exception {
        return mvc.perform(withContext(post("/api/v1/stores"), owner.cookie(), owner.orgId(), null)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(store)));
    }
}
