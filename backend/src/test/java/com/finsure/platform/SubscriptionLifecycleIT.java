package com.finsure.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Read-only mode after a subscription ends, renewals, payments, cancellation, limits, plan changes. */
class SubscriptionLifecycleIT extends AbstractIntegrationTest {

    @Test
    void endedSubscriptionIsReadOnlyUntilRenewed() throws Exception {
        Owner owner = registerOwner("Lapsed Pharma");
        endSubscription(owner.orgId());

        // Reads keep working; write permissions are gone from the effective set.
        mvc.perform(get("/api/v1/stores").cookie(owner.cookie())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/stores/" + owner.storeId()).cookie(owner.cookie())).andExpect(status().isOk());
        List<String> permissions = permissions(owner);
        assertThat(permissions).contains("STORE_VIEW", "DASHBOARD_VIEW", "USER_SESSION_REVOKE").doesNotContain("STORE_MANAGE", "USER_MANAGE");

        // Every change is refused with a clear reason.
        addBranch(owner).andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.error.code", is("SUBSCRIPTION_ENDED")));
        mvc.perform(put("/api/v1/configurations/ORGANIZATION/" + owner.orgId() + "/billing.invoice_prefix").cookie(owner.cookie())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"X\"}"))
                .andExpect(status().isPaymentRequired());
        mvc.perform(post("/api/v1/stores").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("companyId", owner.companyId(),
                                "store", Map.of("name", "Nope", "warehouseEnabled", false)))))
                .andExpect(status().isPaymentRequired());
        mvc.perform(post("/api/v1/invitations").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", uniqueEmail("late"), "roleId", systemRoleId("BILLING_OPERATOR"),
                                "scopeType", "STORE", "scopeId", owner.storeId()))))
                .andExpect(status().isPaymentRequired());

        // Personal actions still work.
        mvc.perform(put("/api/v1/me/profile").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Still Me\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/me/subscription").cookie(owner.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state", is("ENDED")))
                .andExpect(jsonPath("$.data.readOnly", is(true)));
        mvc.perform(get("/api/v1/dashboard/owner").cookie(owner.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscription.state", is("ENDED")));

        // Renewal (start defaults to now because the period has ended) restores changes on the next request.
        renew(owner, null, LocalDate.now().plusDays(90), Map.of("amount", 12000, "paidOn", LocalDate.now().toString(),
                "method", "BANK_TRANSFER", "reference", "NEFT-778")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.subscription.state", is("ACTIVE")))
                .andExpect(jsonPath("$.data.payments.length()", is(1)));
        addBranch(owner).andExpect(status().isCreated());
        assertThat(permissions(owner)).contains("STORE_MANAGE");
    }

    @Test
    void cancellationMakesTheTenantReadOnlyImmediately() throws Exception {
        Owner owner = registerOwner("Cancelled Pharma");
        UUID tenantId = tenantOf(owner.orgId());
        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/subscriptions/cancel").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Customer request\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscription.state", is("ENDED")));
        addBranch(owner).andExpect(status().isPaymentRequired());
        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/subscriptions/cancel").cookie(platformAdmin()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("NO_CURRENT_PERIOD")));
    }

    @Test
    void renewalsDoNotOverlapAndPaymentsAreImmutable() throws Exception {
        Owner owner = registerOwner("Renewal Pharma");
        UUID tenantId = tenantOf(owner.orgId());
        // Explicit start inside the current period overlaps.
        renew(owner, LocalDate.now().plusDays(5), LocalDate.now().plusDays(60), null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("PERIOD_OVERLAP")));
        // Without a start date, the new period follows the current one.
        JsonNode detail = data(renew(owner, null, LocalDate.now().plusDays(120), null).andExpect(status().isCreated()).andReturn());
        JsonNode periods = detail.get("periods");
        assertThat(periods).hasSize(2);
        assertThat(periods.get(0).get("startsAt").asText()).isEqualTo(periods.get(1).get("endsAt").asText());
        assertThat(periods.get(1).get("current").asBoolean()).isTrue();

        String periodId = periods.get(0).get("id").asText();
        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/subscriptions/" + periodId + "/payments").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("amount", 5000, "paidOn", LocalDate.now().toString(),
                                "method", "CHEQUE", "reference", "CHQ-1"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.payments[0].method", is("CHEQUE")));
        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/subscriptions/" + periodId + "/payments").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("amount", -1, "paidOn", LocalDate.now().toString(), "method", "UPI"))))
                .andExpect(status().isBadRequest());
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_payments SET amount = 1 WHERE tenant_id = ?", tenantId))
                .hasMessageContaining("append-only");
        // A period of another tenant is not found through this tenant.
        Owner other = registerOwner("Renewal Other");
        mvc.perform(post("/api/v1/platform/tenants/" + tenantOf(other.orgId()) + "/subscriptions/" + periodId + "/payments")
                        .cookie(platformAdmin()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("amount", 1, "paidOn", LocalDate.now().toString(), "method", "UPI"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void limitOverridesApplyAndPlanChangeDisablesModulesOutsideThePlan() throws Exception {
        Owner owner = registerOwner("Limits Pharma");
        UUID tenantId = tenantOf(owner.orgId());
        // Plan allows 5 stores; override to 1 (the first store already exists).
        mvc.perform(put("/api/v1/platform/tenants/" + tenantId + "/limits").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"maxStores\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.subscription.limits.maxStores", is(1)));
        mvc.perform(post("/api/v1/stores").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("companyId", owner.companyId(),
                                "store", Map.of("name", "Too many", "warehouseEnabled", false)))))
                .andExpect(status().isUnprocessableEntity());

        // A plan without ACCOUNTING: renewing onto it switches the module off for the organization.
        UUID platformOnly = jdbc.queryForObject("""
                INSERT INTO subscription_plans (code, name, max_stores, price, billing_period)
                VALUES ('LITE_' || substr(md5(random()::text), 1, 8), 'Lite', 2, 999, 'MONTHLY') RETURNING id""", UUID.class);
        jdbc.update("INSERT INTO subscription_plan_modules (plan_id, module_code) VALUES (?, 'PLATFORM'), (?, 'PHARMACY')",
                platformOnly, platformOnly);
        Map<String, Object> body = new HashMap<>();
        body.put("planId", platformOnly);
        body.put("endDate", LocalDate.now().plusDays(200).toString());
        mvc.perform(post("/api/v1/platform/tenants/" + tenantId + "/subscriptions").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isCreated());
        Boolean accounting = jdbc.queryForObject("""
                SELECT enabled FROM organization_modules WHERE organization_id = ? AND module_code = 'ACCOUNTING'""",
                Boolean.class, owner.orgId());
        assertThat(accounting).isFalse();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE tenant_id = ? AND action = 'SUBSCRIPTION_RENEWED'
                  AND details->'modulesDisabled' @> '["ACCOUNTING"]'::jsonb""", Integer.class, tenantId)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions renew(Owner owner, LocalDate start, LocalDate end, Map<String, Object> payment) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("planId", testPlanId());
        body.put("startDate", start == null ? null : start.toString());
        body.put("endDate", end.toString());
        body.put("payment", payment);
        return mvc.perform(post("/api/v1/platform/tenants/" + tenantOf(owner.orgId()) + "/subscriptions").cookie(platformAdmin())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private ResultActions addBranch(Owner owner) throws Exception {
        return mvc.perform(post("/api/v1/stores/" + owner.storeId() + "/branches").cookie(owner.cookie())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("code", "B" + System.nanoTime() % 100000, "name", "Branch"))));
    }

    private List<String> permissions(Owner owner) throws Exception {
        JsonNode data = data(mvc.perform(get("/api/v1/me/permissions").cookie(owner.cookie())).andExpect(status().isOk()).andReturn());
        List<String> codes = new ArrayList<>();
        data.get("permissions").forEach(p -> codes.add(p.asText()));
        return codes;
    }
}
