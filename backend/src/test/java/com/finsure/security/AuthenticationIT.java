package com.finsure.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spec scenarios 5, 21 and 22: custom filter authentication, session lifecycle and revocation. */
class AuthenticationIT extends AbstractIntegrationTest {

    @Test
    void unauthenticatedRequestIsRejectedByFilterWith401() throws Exception {
        mvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success", is(false)))
                .andExpect(jsonPath("$.error.code", is("UNAUTHENTICATED")));
        mvc.perform(get("/api/v1/stores"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void forgedOrUnknownSessionCookieIsRejected() throws Exception {
        mvc.perform(get("/api/v1/auth/me").cookie(new Cookie(COOKIE, "bm90LWEtcmVhbC1zZXNzaW9u")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").cookie(new Cookie(COOKIE, "%%%garbage")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void accountSetupCreatesSessionCookieThatIsHttpOnly() throws Exception {
        // Public self-registration no longer exists.
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", uniqueEmail("nobody"), "password", PASSWORD))))
                .andExpect(status().isUnauthorized());

        String email = uniqueEmail("asha");
        Map<String, Object> tenant = new java.util.HashMap<>();
        tenant.put("businessName", "Asha Medicals");
        tenant.put("ownerEmail", email);
        tenant.put("ownerFullName", "Asha Patel");
        tenant.put("planId", testPlanId());
        tenant.put("startDate", java.time.LocalDate.now().toString());
        tenant.put("endDate", java.time.LocalDate.now().plusDays(30).toString());
        mvc.perform(post("/api/v1/platform/tenants").cookie(platformAdmin()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(tenant)))
                .andExpect(status().isCreated());
        // The pending owner cannot sign in before choosing a password.
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
                .andExpect(status().isUnauthorized());

        MvcResult result = mvc.perform(post("/api/v1/auth/account-setup/complete").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", lastEmailToken(email), "password", PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.organizations[0].name", is("Asha Medicals")))
                .andExpect(jsonPath("$.data.organizations[0].owner", is(true)))
                .andReturn();
        String setCookie = result.getResponse().getHeaders("Set-Cookie").stream()
                .filter(h -> h.startsWith(COOKIE + "=")).findFirst().orElseThrow();
        assertThat(setCookie).contains("HttpOnly").contains("SameSite=Lax").contains("Path=/");

        Cookie cookie = sessionCookie(result);
        mvc.perform(get("/api/v1/auth/me").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fullName", is("Asha Patel")));
    }

    @Test
    void sessionStoresIdentityOnlyNoPermissions() throws Exception {
        Owner owner = registerOwner("Identity Only Pharma");
        List<String> attributes = jdbc.queryForList("""
                SELECT a.attribute_name FROM spring_session_attributes a
                JOIN spring_session s ON s.primary_id = a.session_primary_id
                WHERE s.principal_name = ?""", String.class, owner.userId().toString());
        assertThat(attributes).isNotEmpty();
        assertThat(attributes).allMatch(name -> name.startsWith("FINSURE_")
                || name.equals("org.springframework.session.FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME"));
        assertThat(attributes).noneMatch(name -> name.toLowerCase().contains("permission") || name.contains("SPRING_SECURITY"));
    }

    @Test
    void loginWithWrongPasswordFailsAndIsAudited() throws Exception {
        Owner owner = registerOwner("Wrong Password Pharma");
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", owner.email(), "password", "Nope12345"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code", is("INVALID_CREDENTIALS")));
        Integer failures = jdbc.queryForObject("""
                SELECT count(*) FROM login_audit_logs WHERE user_id = ? AND event_type = 'LOGIN_FAILURE'""",
                Integer.class, owner.userId());
        assertThat(failures).isEqualTo(1);
    }

    @Test
    void logoutInvalidatesSession() throws Exception {
        Owner owner = registerOwner("Logout Pharma");
        Cookie cookie = login(owner.email(), PASSWORD);
        mvc.perform(get("/api/v1/auth/session").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authenticated", is(true)));
        mvc.perform(post("/api/v1/auth/logout").cookie(cookie)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
        // The registration session is unaffected by logging out another session.
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isOk());
    }

    @Test
    void deactivatedUserIsRejectedOnNextRequest() throws Exception {
        Owner owner = registerOwner("Deactivated Pharma");
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isOk());
        jdbc.update("UPDATE users SET status = 'INACTIVE' WHERE id = ?", owner.userId());
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code", is("ACCOUNT_INACTIVE")));
    }

    @Test
    void userCanListAndRevokeOwnOtherSessions() throws Exception {
        Owner owner = registerOwner("Multi Session Pharma");
        Cookie second = login(owner.email(), PASSWORD);

        MvcResult list = mvc.perform(get("/api/v1/auth/sessions").cookie(owner.cookie()))
                .andExpect(status().isOk()).andReturn();
        JsonNode sessions = data(list);
        assertThat(sessions.size()).isEqualTo(2);
        String otherHandle = null;
        for (JsonNode s : sessions) {
            assertThat(s.get("handle").asText()).hasSize(64);
            if (!s.get("current").asBoolean()) {
                otherHandle = s.get("handle").asText();
            }
        }
        assertThat(otherHandle).isNotNull();
        mvc.perform(delete("/api/v1/auth/sessions/" + otherHandle).cookie(owner.cookie())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").cookie(second)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isOk());
    }

    @Test
    void ownerCanRevokeMemberSessionsAdministratively() throws Exception {
        Owner owner = registerOwner("Admin Revoke Pharma");
        UUID tenant = tenantOf(owner.orgId());
        String email = uniqueEmail("cashier");
        UUID cashier = createUser(email);
        addOrgMember(tenant, owner.orgId(), cashier);
        assignStoreRole(tenant, owner.storeId(), cashier, "BILLING_OPERATOR");
        Cookie cashierCookie = login(email, PASSWORD);
        mvc.perform(get("/api/v1/auth/me").cookie(cashierCookie)).andExpect(status().isOk());

        // The cashier cannot revoke the owner's sessions.
        mvc.perform(withContext(delete("/api/v1/admin/users/" + owner.userId() + "/sessions"), cashierCookie,
                owner.orgId(), null, null)).andExpect(status().isForbidden());

        mvc.perform(withContext(delete("/api/v1/admin/users/" + cashier + "/sessions"), owner.cookie(),
                        owner.orgId(), null, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revoked", is(1)));
        mvc.perform(get("/api/v1/auth/me").cookie(cashierCookie)).andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentSessionLimitEvictsOldestSession() throws Exception {
        Owner owner = registerOwner("Session Limit Pharma");
        UUID defId = jdbc.queryForObject("SELECT id FROM configuration_definitions WHERE config_key = 'security.max_concurrent_sessions'", UUID.class);
        jdbc.update("INSERT INTO configuration_values (definition_id, scope_type, value) VALUES (?, 'PLATFORM', '2'::jsonb)", defId);
        try {
            Cookie second = login(owner.email(), PASSWORD);
            Cookie third = login(owner.email(), PASSWORD); // evicts the oldest (registration) session
            mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/v1/auth/me").cookie(second)).andExpect(status().isOk());
            mvc.perform(get("/api/v1/auth/me").cookie(third)).andExpect(status().isOk());
        } finally {
            jdbc.update("DELETE FROM configuration_values WHERE definition_id = ? AND scope_type = 'PLATFORM'", defId);
        }
    }

    @Test
    void forgotAndResetPasswordFlowRevokesSessions() throws Exception {
        Owner owner = registerOwner("Reset Pharma");
        mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", owner.email()))))
                .andExpect(status().isOk());
        // Unknown accounts get the same response.
        mvc.perform(post("/api/v1/auth/forgot-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", uniqueEmail("nobody")))))
                .andExpect(status().isOk());

        // The owner received two emails: the account setup link and now the reset link.
        String token = java.net.URLDecoder.decode(lastEmailToken(owner.email()), java.nio.charset.StandardCharsets.UTF_8);

        mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "newPassword", "short"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("WEAK_PASSWORD")));
        mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "newPassword", "NewSecret456"))))
                .andExpect(status().isOk());

        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isUnauthorized());
        login(owner.email(), "NewSecret456");
        // Tokens are single use.
        mvc.perform(post("/api/v1/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "newPassword", "Another789"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_RESET_TOKEN")));
    }

    @Test
    void stateChangingRequestsDoNotRequireCsrfToken() throws Exception {
        Owner owner = registerOwner("No Csrf Pharma");
        // POST with only the session cookie: no CSRF token header or parameter is needed (by requirement).
        mvc.perform(post("/api/v1/notifications/read-all").cookie(owner.cookie()))
                .andExpect(status().isOk());
    }

    @Test
    void publicHealthEndpointIsReachableAndResponsesCarryRequestId() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Request-Id"));
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
    }

    @Test
    void simultaneousSignInsOfOneAccountAllSucceed() throws Exception {
        Owner owner = registerOwner("Parallel Login Pharma");
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of("email", owner.email(), "password", PASSWORD))))
                        .andReturn().getResponse().getStatus()));
            }
            for (var r : results) {
                assertThat(r.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdown();
        }
    }
}
