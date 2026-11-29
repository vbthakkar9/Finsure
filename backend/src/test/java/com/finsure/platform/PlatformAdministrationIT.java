package com.finsure.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.subscription.SubscriptionReminderService;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Platform console: plans, users and platform administrators, renewal reminders, audit, dashboard. */
class PlatformAdministrationIT extends AbstractIntegrationTest {

    @Autowired
    private SubscriptionReminderService reminderService;

    @Test
    void plansAreManagedAndPlansInUseCannotBeDeleted() throws Exception {
        String code = "GOLD_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Map<String, Object> plan = planBody(code, "Gold", List.of("PHARMACY"));
        JsonNode created = data(mvc.perform(post("/api/v1/platform/plans").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(plan)))
                .andExpect(status().isCreated()).andReturn());
        assertThat(created.get("modules").toString()).contains("PLATFORM").contains("PHARMACY").doesNotContain("ACCOUNTING");
        mvc.perform(post("/api/v1/platform/plans").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(plan)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("PLAN_CODE_EXISTS")));
        plan.put("modules", List.of("NOPE"));
        plan.put("code", code + "X");
        mvc.perform(post("/api/v1/platform/plans").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(plan)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("UNKNOWN_MODULE")));

        String id = created.get("id").asText();
        Map<String, Object> update = planBody(code, "Gold plus", List.of("PHARMACY", "ACCOUNTING"));
        update.put("version", created.get("version").asLong());
        update.put("maxStores", 20);
        mvc.perform(put("/api/v1/platform/plans/" + id).cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(update)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("Gold plus")))
                .andExpect(jsonPath("$.data.maxStores", is(20)))
                .andExpect(jsonPath("$.data.modules", hasItem("ACCOUNTING")));
        // Stale version.
        mvc.perform(put("/api/v1/platform/plans/" + id).cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(update)))
                .andExpect(status().isConflict());

        // The TRIAL plan is used by tenants: delete refused. The unused plan can be deleted.
        mvc.perform(delete("/api/v1/platform/plans/" + testPlanId()).cookie(platformAdmin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("PLAN_IN_USE")));
        mvc.perform(delete("/api/v1/platform/plans/" + id).cookie(platformAdmin())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/platform/plans/" + id).cookie(platformAdmin())).andExpect(status().isNotFound());
    }

    @Test
    void usersCanBeFoundLockedUnlockedAndGivenPlatformAdministration() throws Exception {
        Owner owner = registerOwner("Support Desk Pharma");
        JsonNode found = data(mvc.perform(get("/api/v1/platform/users").param("q", owner.email()).cookie(platformAdmin()))
                .andExpect(status().isOk()).andReturn());
        assertThat(found.get("totalItems").asLong()).isEqualTo(1);
        mvc.perform(get("/api/v1/platform/users/" + owner.userId()).cookie(platformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberships[0].organizationName", is("Support Desk Pharma")))
                .andExpect(jsonPath("$.data.memberships[0].owner", is(true)));

        // Lock: sessions end and sign-in is refused; unlock restores sign-in.
        mvc.perform(post("/api/v1/platform/users/" + owner.userId() + "/lock").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Suspicious activity\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("LOCKED")));
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", owner.email(), "password", PASSWORD))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/platform/users/" + owner.userId() + "/unlock").cookie(platformAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("ACTIVE")));
        login(owner.email(), PASSWORD);

        mvc.perform(post("/api/v1/platform/users/" + owner.userId() + "/password-reset").cookie(platformAdmin()))
                .andExpect(status().isOk());
        verify(notificationSender, atLeastOnce()).sendEmail(eq(owner.email()), anyString(), contains("reset-password?token="));

        // Grant and revoke platform administration; the new admin can use the console.
        mvc.perform(post("/api/v1/platform/users/" + owner.userId() + "/platform-admin").cookie(platformAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.platformAdmin", is(true)));
        Cookie promoted = login(owner.email(), PASSWORD);
        mvc.perform(get("/api/v1/platform/dashboard").cookie(promoted)).andExpect(status().isOk());
        // Nobody can remove their own administration or lock themselves.
        mvc.perform(delete("/api/v1/platform/users/" + owner.userId() + "/platform-admin").cookie(promoted))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("SELF_MANAGEMENT")));
        mvc.perform(delete("/api/v1/platform/users/" + owner.userId() + "/platform-admin").cookie(platformAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.platformAdmin", is(false)));
        mvc.perform(get("/api/v1/platform/dashboard").cookie(promoted)).andExpect(status().isForbidden());

        for (String action : List.of("USER_LOCKED", "USER_UNLOCKED", "PASSWORD_RESET_SENT", "PLATFORM_ADMIN_GRANTED",
                "PLATFORM_ADMIN_REVOKED")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE entity_id = ? AND action = ?",
                    Integer.class, owner.userId(), action)).as(action).isEqualTo(1);
        }
    }

    @Test
    void renewalRemindersAreSentOncePerThresholdAndOnceWhenEnded() throws Exception {
        Owner owner = registerOwner("Reminder Pharma");
        UUID tenantId = tenantOf(owner.orgId());
        // Ends in about 5 days: the 7-day threshold is due (and covers 15).
        jdbc.update("UPDATE tenant_subscriptions SET ends_at = now() + interval '5 days' WHERE tenant_id = ?", tenantId);
        reminderService.run();
        reminderService.run();
        assertThat(notifications(owner.userId(), "SUBSCRIPTION_EXPIRING")).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT r.days_before FROM subscription_reminders r JOIN tenant_subscriptions ts ON ts.id = r.tenant_subscription_id
                WHERE ts.tenant_id = ? ORDER BY 1""", Integer.class, tenantId)).containsExactly(7, 15);
        verify(notificationSender, atLeastOnce()).sendEmail(eq(owner.email()), contains("ends in"), anyString());

        // One day left: the 1-day reminder.
        jdbc.update("UPDATE tenant_subscriptions SET ends_at = now() + interval '20 hours' WHERE tenant_id = ?", tenantId);
        reminderService.run();
        assertThat(notifications(owner.userId(), "SUBSCRIPTION_EXPIRING")).isEqualTo(2);

        // Ended: one "ended" notice, never repeated.
        endSubscription(owner.orgId());
        reminderService.run();
        reminderService.run();
        assertThat(notifications(owner.userId(), "SUBSCRIPTION_ENDED")).isEqualTo(1);

        // A tenant renewed in advance is not reminded.
        Owner renewed = registerOwner("Renewed Early Pharma");
        UUID renewedTenant = tenantOf(renewed.orgId());
        jdbc.update("UPDATE tenant_subscriptions SET ends_at = now() + interval '3 days' WHERE tenant_id = ?", renewedTenant);
        Map<String, Object> body = new HashMap<>();
        body.put("planId", testPlanId());
        body.put("endDate", LocalDate.now().plusDays(60).toString());
        mvc.perform(post("/api/v1/platform/tenants/" + renewedTenant + "/subscriptions").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isCreated());
        reminderService.run();
        assertThat(notifications(renewed.userId(), "SUBSCRIPTION_EXPIRING")).isZero();
    }

    @Test
    void auditSignInsAndDashboardAreAvailableToPlatformAdministrators() throws Exception {
        Owner owner = registerOwner("Audit Trail Pharma");
        UUID tenantId = tenantOf(owner.orgId());
        JsonNode audit = data(mvc.perform(get("/api/v1/platform/audit").param("tenantId", tenantId.toString())
                        .param("action", "tenant_created").cookie(platformAdmin()))
                .andExpect(status().isOk()).andReturn());
        assertThat(audit.get("totalItems").asLong()).isEqualTo(1);
        assertThat(audit.get("items").get(0).get("tenantName").asText()).isEqualTo("Audit Trail Pharma");
        JsonNode security = data(mvc.perform(get("/api/v1/platform/audit").param("tenantId", tenantId.toString())
                        .param("category", "DATA").cookie(platformAdmin()))
                .andExpect(status().isOk()).andReturn());
        security.get("items").forEach(i -> assertThat(i.get("category").asText()).isEqualTo("DATA"));

        JsonNode logins = data(mvc.perform(get("/api/v1/platform/logins").param("email", owner.email())
                        .param("from", LocalDate.now().minusDays(1).toString()).cookie(platformAdmin()))
                .andExpect(status().isOk()).andReturn());
        assertThat(logins.get("items").get(0).get("eventType").asText()).isIn("ACCOUNT_SETUP_COMPLETED", "LOGIN_SUCCESS");
        assertThat(data(mvc.perform(get("/api/v1/platform/logins").param("email", owner.email())
                        .param("to", LocalDate.now().minusDays(2).toString()).cookie(platformAdmin()))
                .andExpect(status().isOk()).andReturn()).get("totalItems").asLong()).isZero();

        JsonNode dashboard = data(mvc.perform(get("/api/v1/platform/dashboard").cookie(platformAdmin()))
                .andExpect(status().isOk()).andReturn());
        assertThat(dashboard.get("tenantsActive").asLong()).isPositive();
        assertThat(dashboard.get("subscriptionsActive").asLong()).isPositive();
        assertThat(dashboard.get("paymentsByMonth")).hasSize(6);
        assertThat(dashboard.get("newTenantsThisMonth").asLong()).isPositive();
    }

    private Map<String, Object> planBody(String code, String name, List<String> modules) {
        Map<String, Object> plan = new HashMap<>();
        plan.put("code", code);
        plan.put("name", name);
        plan.put("maxOrganizations", 2);
        plan.put("maxCompanies", 4);
        plan.put("maxStores", 10);
        plan.put("maxUsers", 25);
        plan.put("price", 2999);
        plan.put("billingPeriod", "MONTHLY");
        plan.put("modules", modules);
        plan.put("active", true);
        return plan;
    }

    private int notifications(UUID userId, String type) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM notifications WHERE user_id = ? AND type = ?",
                Integer.class, userId, type);
        return n == null ? 0 : n;
    }
}
