package com.finsure.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3: store receipt profile and organization profile (not inherited settings). */
class ProfileSettingsIT extends AbstractIntegrationTest {

    @Test
    void storeReceiptProfile() throws Exception {
        Owner owner = registerOwner("Receipt Pharma");
        JsonNode initial = getJson(owner.cookie(), "/api/v1/stores/" + owner.storeId() + "/settings");
        assertThat(initial.get("receiptHeader").isNull()).isTrue();
        long version = initial.get("version").asLong();

        Map<String, Object> body = new HashMap<>();
        body.put("receiptHeader", "Receipt Pharma, MG Road");
        body.put("receiptFooter", "Get well soon");
        body.put("pharmacistName", "R. Shah");
        body.put("pharmacistRegistrationNumber", "GPC-12345");
        body.put("version", version);
        putJson(owner.cookie(), "/api/v1/stores/" + owner.storeId() + "/settings", body).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pharmacistName", is("R. Shah")));
        // A stale version is rejected.
        putJson(owner.cookie(), "/api/v1/stores/" + owner.storeId() + "/settings", body)
                .andExpect(status().isConflict());
        assertThat(getJson(owner.cookie(), "/api/v1/stores/" + owner.storeId() + "/settings").get("receiptFooter").asText())
                .isEqualTo("Get well soon");

        Integer audits = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE store_id = ? AND action = 'STORE_SETTINGS_UPDATED'""",
                Integer.class, owner.storeId());
        assertThat(audits).isEqualTo(1);

        // Staff can read it (STORE_VIEW) but not change it; other tenants cannot read it.
        UUID tenant = tenantOf(owner.orgId());
        String email = uniqueEmail("receipt-op");
        UUID operator = createUser(email);
        addOrgMember(tenant, owner.orgId(), operator);
        assignStoreRole(tenant, owner.storeId(), operator, "BILLING_OPERATOR");
        Cookie op = login(email, PASSWORD);
        getJson(op, "/api/v1/stores/" + owner.storeId() + "/settings");
        body.put("version", version + 1);
        putJson(op, "/api/v1/stores/" + owner.storeId() + "/settings", body).andExpect(status().isForbidden());

        Owner other = registerOwner("Receipt Other");
        mvc.perform(get("/api/v1/stores/" + owner.storeId() + "/settings").cookie(other.cookie()))
                .andExpect(status().isForbidden());
    }

    @Test
    void organizationProfile() throws Exception {
        Owner owner = registerOwner("Org Profile Pharma");
        String path = "/api/v1/organizations/" + owner.orgId();
        long version = getJson(owner.cookie(), path).get("version").asLong();

        Map<String, Object> body = new HashMap<>();
        body.put("name", "Org Profile Pharma");
        body.put("businessType", "PROPRIETORSHIP");
        body.put("email", "accounts@example.com");
        body.put("city", "Ahmedabad");
        body.put("stateCode", "24");
        body.put("pincode", "380001");
        body.put("invoiceTerms", "Goods once sold will not be taken back.");
        body.put("version", version);
        putJson(owner.cookie(), path, body).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.invoiceTerms", is("Goods once sold will not be taken back.")));

        body.put("version", version + 1);
        body.put("pincode", "012345");
        putJson(owner.cookie(), path, body).andExpect(status().isBadRequest());

        Owner other = registerOwner("Org Profile Other");
        mvc.perform(get(path).cookie(other.cookie())).andExpect(status().isForbidden());
    }

    private JsonNode getJson(Cookie cookie, String path) throws Exception {
        return data(mvc.perform(get(path).cookie(cookie)).andExpect(status().isOk()).andReturn());
    }

    private ResultActions putJson(Cookie cookie, String path, Map<String, Object> body) throws Exception {
        return mvc.perform(put(path).cookie(cookie).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }
}
