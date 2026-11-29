package com.finsure.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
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

/** Platform console: tenant creation, owner account setup, suspension, access rules. */
class PlatformTenantIT extends AbstractIntegrationTest {

    @Test
    void createTenantWithNewOwnerWhoSetsPasswordAndOwnsTheSetup() throws Exception {
        String email = uniqueEmail("new-owner");
        JsonNode tenant = data(createTenant(email, "Gupta Medicos", LocalDate.now(), LocalDate.now().plusDays(29), true)
                .andExpect(status().isCreated()).andReturn());
        UUID tenantId = UUID.fromString(tenant.get("id").asText());
        assertThat(tenant.get("subscription").get("state").asText()).isEqualTo("ACTIVE");
        assertThat(tenant.get("payments")).hasSize(1);
        assertThat(tenant.get("organizations").get(0).get("owner").get("status").asText()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE lower(email) = ?", String.class, email)).isEqualTo("PENDING");

        // Pending owners cannot sign in; the setup link is single use.
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized());
        String token = lastEmailToken(email);
        mvc.perform(post("/api/v1/auth/account-setup/preview").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email", is(email)))
                .andExpect(jsonPath("$.data.tenantName", is("Gupta Medicos")));
        mvc.perform(post("/api/v1/auth/account-setup/complete").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", "short"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("WEAK_PASSWORD")));
        Cookie owner = sessionCookie(completeAccountSetup(token, PASSWORD));
        mvc.perform(post("/api/v1/auth/account-setup/complete").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", PASSWORD))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_SETUP_LINK")));

        // The owner has organization, company and first store.
        JsonNode tree = data(mvc.perform(get("/api/v1/me/context").cookie(owner)).andExpect(status().isOk()).andReturn());
        assertThat(tree.get(0).get("name").asText()).isEqualTo("Gupta Medicos");
        assertThat(tree.get(0).get("owner").asBoolean()).isTrue();
        assertThat(tree.get(0).get("companies").get(0).get("stores").get(0).get("name").asText()).isEqualTo("Gupta Main");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE tenant_id = ? AND action = 'TENANT_CREATED'",
                Integer.class, tenantId)).isEqualTo(1);

        // The platform list finds it by owner email.
        JsonNode list = data(mvc.perform(get("/api/v1/platform/tenants").param("q", email).cookie(platformAdmin()))
                .andExpect(status().isOk()).andReturn());
        assertThat(list.get("totalItems").asLong()).isEqualTo(1);
        assertThat(list.get("items").get(0).get("subscriptionState").asText()).isEqualTo("ACTIVE");
        assertThat(list.get("items").get(0).get("daysLeft").asLong()).isBetween(29L, 30L);
    }

    @Test
    void setupLinkCanBeResentAndOldLinkStopsWorking() throws Exception {
        String email = uniqueEmail("resend-owner");
        JsonNode tenant = data(createTenant(email, "Resend Pharma", LocalDate.now(), LocalDate.now().plusDays(10), false)
                .andExpect(status().isCreated()).andReturn());
        String first = lastEmailToken(email);
        String tenantId = tenant.get("id").asText();
        String ownerId = tenant.get("organizations").get(0).get("owner").get("userId").asText();
        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/owners/" + ownerId + "/setup-link").cookie(platformAdmin()))
                .andExpect(status().isOk());
        String second = lastEmailToken(email);
        assertThat(second).isNotEqualTo(first);
        mvc.perform(post("/api/v1/auth/account-setup/preview").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", first))))
                .andExpect(status().isBadRequest());
        completeAccountSetup(second, PASSWORD);
        // Once set up, no further links.
        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/owners/" + ownerId + "/setup-link").cookie(platformAdmin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("ACCOUNT_ALREADY_SET_UP")));
    }

    @Test
    void suspendingATenantBlocksMembersUntilReactivated() throws Exception {
        Owner owner = registerOwner("Suspend Me Pharma");
        UUID tenantId = tenantOf(owner.orgId());
        mvc.perform(get("/api/v1/stores").cookie(owner.cookie())).andExpect(status().isOk());

        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/suspend").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Unpaid\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("SUSPENDED")));
        // The owner had no other membership, so the session was ended.
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isUnauthorized());
        Cookie again = login(owner.email(), PASSWORD);
        mvc.perform(get("/api/v1/stores").cookie(again)).andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/reactivate").cookie(platformAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("ACTIVE")));
        mvc.perform(get("/api/v1/stores").cookie(again)).andExpect(status().isOk());

        mvc.perform(put("/api/v1/platform/tenants/" + tenantId).cookie(platformAdmin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Renamed Pharma\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.name", is("Renamed Pharma")));
    }

    @Test
    void platformApiIsForPlatformAdministratorsOnly() throws Exception {
        Owner owner = registerOwner("Not Admin Pharma");
        for (String path : new String[]{"/api/v1/platform/tenants", "/api/v1/platform/plans", "/api/v1/platform/users",
                "/api/v1/platform/audit", "/api/v1/platform/dashboard", "/api/v1/platform/tenants/" + tenantOf(owner.orgId())}) {
            mvc.perform(get(path).cookie(owner.cookie())).andExpect(status().isForbidden());
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
        createTenantAs(owner.cookie(), uniqueEmail("x"), "Sneaky", LocalDate.now(), LocalDate.now().plusDays(5), false)
                .andExpect(status().isForbidden());
    }

    @Test
    void creationValidatesPlanPeriodAndExistingAccounts() throws Exception {
        createTenant(uniqueEmail("bad-period"), "Bad Period", LocalDate.now(), LocalDate.now().minusDays(1), false)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("INVALID_PERIOD")));

        UUID inactivePlan = jdbc.queryForObject("""
                INSERT INTO subscription_plans (code, name, price, billing_period, is_active)
                VALUES ('OLD_' || substr(md5(random()::text), 1, 8), 'Old plan', 0, 'MONTHLY', FALSE) RETURNING id""", UUID.class);
        Map<String, Object> body = body(uniqueEmail("old-plan"), "Old Plan Pharma", LocalDate.now(), LocalDate.now().plusDays(5), false);
        body.put("planId", inactivePlan);
        mvc.perform(post("/api/v1/platform/tenants").cookie(platformAdmin()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("PLAN_NOT_AVAILABLE")));

        String locked = uniqueEmail("locked");
        UUID lockedId = createUser(locked);
        jdbc.update("UPDATE users SET status = 'LOCKED' WHERE id = ?", lockedId);
        createTenant(locked, "Locked Owner", LocalDate.now(), LocalDate.now().plusDays(5), false)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("ACCOUNT_NOT_ACTIVE")));
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions createTenant(String email, String name, LocalDate start, LocalDate end, boolean payment) throws Exception {
        return createTenantAs(platformAdmin(), email, name, start, end, payment);
    }

    private ResultActions createTenantAs(Cookie cookie, String email, String name, LocalDate start, LocalDate end,
                                         boolean payment) throws Exception {
        return mvc.perform(post("/api/v1/platform/tenants").cookie(cookie).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body(email, name, start, end, payment))));
    }

    private Map<String, Object> body(String email, String name, LocalDate start, LocalDate end, boolean payment) {
        Map<String, Object> body = new HashMap<>();
        body.put("businessName", name);
        body.put("ownerEmail", email);
        body.put("ownerFullName", "Owner " + name);
        body.put("storeName", name.split(" ")[0] + " Main");
        body.put("storeCity", "Indore");
        body.put("storeStateCode", "23");
        body.put("planId", testPlanId());
        body.put("startDate", start.toString());
        body.put("endDate", end.toString());
        if (payment) {
            body.put("payment", Map.of("amount", 4999, "paidOn", LocalDate.now().toString(), "method", "UPI",
                    "reference", "UPI-123456"));
        }
        return body;
    }
}
