package com.finsure.organization;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 3: module enablement within the subscription plan. */
class ModuleEnablementIT extends AbstractIntegrationTest {

    @Test
    void disablingAModuleHidesAndBlocksItsSettings() throws Exception {
        Owner owner = registerOwner("Module Pharma");
        JsonNode modules = modules(owner);
        JsonNode pharmacy = module(modules, "PHARMACY");
        assertThat(pharmacy.get("enabled").asBoolean()).isTrue();
        assertThat(pharmacy.get("inPlan").asBoolean()).isTrue();
        assertThat(module(modules, "PLATFORM").get("core").asBoolean()).isTrue();
        assertThat(module(modules, "HOSPITAL").get("available").asBoolean()).isFalse();

        toggleModule(owner.cookie(), owner.orgId(), "PHARMACY", false).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled", is(false)));
        assertThat(effectiveKeys(owner)).doesNotContain("billing.invoice_prefix").contains("general.currency");
        setPrefix(owner).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("MODULE_DISABLED")));
        mvc.perform(get("/api/v1/configurations/keys/billing.invoice_prefix/chain").param("scope", "ORGANIZATION")
                        .param("scopeId", owner.orgId().toString()).cookie(owner.cookie()))
                .andExpect(status().isBadRequest());

        toggleModule(owner.cookie(), owner.orgId(), "PHARMACY", true).andExpect(status().isOk());
        assertThat(effectiveKeys(owner)).contains("billing.invoice_prefix");
        setPrefix(owner).andExpect(status().isOk());

        Integer audits = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE organization_id = ? AND action IN ('MODULE_ENABLED', 'MODULE_DISABLED')""",
                Integer.class, owner.orgId());
        assertThat(audits).isEqualTo(2);
        // Toggling to the current state changes nothing.
        toggleModule(owner.cookie(), owner.orgId(), "PHARMACY", true).andExpect(status().isOk());
        Integer after = jdbc.queryForObject("""
                SELECT count(*) FROM audit_logs WHERE organization_id = ? AND action IN ('MODULE_ENABLED', 'MODULE_DISABLED')""",
                Integer.class, owner.orgId());
        assertThat(after).isEqualTo(2);
    }

    @Test
    void onlyPlanModulesThatAreAvailableAndNotCoreCanBeSwitched() throws Exception {
        Owner owner = registerOwner("Plan Module Pharma");
        toggleModule(owner.cookie(), owner.orgId(), "PLATFORM", false)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("MODULE_CORE")));
        toggleModule(owner.cookie(), owner.orgId(), "HOSPITAL", true)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code", is("MODULE_NOT_AVAILABLE")));
        toggleModule(owner.cookie(), owner.orgId(), "NOPE", true).andExpect(status().isNotFound());

        // Remove ACCOUNTING from this tenant's plan: it can be turned off but not on again.
        UUID tenant = tenantOf(owner.orgId());
        UUID planId = jdbc.queryForObject("SELECT plan_id FROM tenant_subscriptions WHERE tenant_id = ?", UUID.class, tenant);
        UUID customPlan = jdbc.queryForObject("""
                INSERT INTO subscription_plans (code, name, max_organizations, max_companies, max_stores, max_users,
                                                storage_limit_mb, price, billing_period)
                SELECT 'T' || substr(md5(random()::text), 1, 10), 'Test plan', max_organizations, max_companies, max_stores,
                       max_users, storage_limit_mb, price, 'MONTHLY'
                FROM subscription_plans WHERE id = ? RETURNING id""", UUID.class, planId);
        jdbc.update("""
                INSERT INTO subscription_plan_modules (plan_id, module_code) VALUES (?, 'PLATFORM'), (?, 'PHARMACY')""",
                customPlan, customPlan);
        jdbc.update("UPDATE tenant_subscriptions SET plan_id = ? WHERE tenant_id = ?", customPlan, tenant);

        assertThat(module(modules(owner), "ACCOUNTING").get("inPlan").asBoolean()).isFalse();
        toggleModule(owner.cookie(), owner.orgId(), "ACCOUNTING", false).andExpect(status().isOk());
        toggleModule(owner.cookie(), owner.orgId(), "ACCOUNTING", true)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code", is("MODULE_NOT_IN_PLAN")));
    }

    @Test
    void permissionsOfADisabledModuleStopWorkingOnTheNextRequest() throws Exception {
        Owner owner = registerOwner("Ledger Pharma");
        UUID tenant = tenantOf(owner.orgId());
        String code = "ZZ_TEST_LEDGER_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        jdbc.update("""
                INSERT INTO permissions (code, name, module_code, category, scope_level)
                VALUES (?, 'Test ledger', 'ACCOUNTING', 'TEST', 'ORGANIZATION')""", code);
        try {
            UUID role = jdbc.queryForObject("""
                    INSERT INTO roles (tenant_id, organization_id, code, name, scope_level)
                    VALUES (?, ?, 'LEDGER_TEST', 'Ledger test', 'ORGANIZATION') RETURNING id""", UUID.class, tenant, owner.orgId());
            jdbc.update("INSERT INTO role_permissions (role_id, permission_id) SELECT ?, id FROM permissions WHERE code = ?",
                    role, code);
            jdbc.update("INSERT INTO user_roles (tenant_id, organization_id, user_id, role_id) VALUES (?, ?, ?, ?)",
                    tenant, owner.orgId(), owner.userId(), role);

            assertThat(permissions(owner)).contains(code);
            toggleModule(owner.cookie(), owner.orgId(), "ACCOUNTING", false).andExpect(status().isOk());
            assertThat(permissions(owner)).doesNotContain(code).contains("STORE_VIEW");
            toggleModule(owner.cookie(), owner.orgId(), "ACCOUNTING", true).andExpect(status().isOk());
            assertThat(permissions(owner)).contains(code);
        } finally {
            jdbc.update("DELETE FROM role_permissions WHERE permission_id = (SELECT id FROM permissions WHERE code = ?)", code);
            jdbc.update("DELETE FROM permissions WHERE code = ?", code);
        }
    }

    @Test
    void moduleManagementRequiresPermissionAndMembership() throws Exception {
        Owner owner = registerOwner("Module Guard Pharma");
        Owner other = registerOwner("Module Guard Other");
        UUID tenant = tenantOf(owner.orgId());

        Cookie admin = orgMemberWithRole(owner, "ORG_ADMIN", "mod-admin");
        toggleModule(admin, owner.orgId(), "ACCOUNTING", false).andExpect(status().isOk());

        String managerEmail = uniqueEmail("mod-manager");
        UUID manager = createUser(managerEmail);
        addOrgMember(tenant, owner.orgId(), manager);
        assignCompanyRole(tenant, owner.companyId(), manager, "COMPANY_MANAGER");
        Cookie managerCookie = login(managerEmail, PASSWORD);
        toggleModule(managerCookie, owner.orgId(), "ACCOUNTING", true).andExpect(status().isForbidden());
        // Members can still read which modules are on.
        mvc.perform(get("/api/v1/organizations/" + owner.orgId() + "/modules").cookie(managerCookie))
                .andExpect(status().isOk());

        toggleModule(other.cookie(), owner.orgId(), "ACCOUNTING", true).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/organizations/" + owner.orgId() + "/features").cookie(other.cookie()))
                .andExpect(status().isForbidden());
        assertThat(module(modules(owner), "ACCOUNTING").get("enabled").asBoolean()).isFalse();
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions toggleModule(Cookie cookie, UUID orgId, String code, boolean enabled) throws Exception {
        return mvc.perform(put("/api/v1/organizations/" + orgId + "/modules/" + code).cookie(cookie)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("enabled", enabled))));
    }

    private ResultActions setPrefix(Owner owner) throws Exception {
        return mvc.perform(put("/api/v1/configurations/ORGANIZATION/" + owner.orgId() + "/billing.invoice_prefix")
                .cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("value", "MP"))));
    }

    private JsonNode modules(Owner owner) throws Exception {
        return data(mvc.perform(get("/api/v1/organizations/" + owner.orgId() + "/modules").cookie(owner.cookie()))
                .andExpect(status().isOk()).andReturn());
    }

    private static JsonNode module(JsonNode modules, String code) {
        for (JsonNode m : modules) {
            if (code.equals(m.get("code").asText())) {
                return m;
            }
        }
        throw new AssertionError("Module not listed: " + code);
    }

    private java.util.List<String> effectiveKeys(Owner owner) throws Exception {
        JsonNode list = data(mvc.perform(withContext(get("/api/v1/configurations/effective"), owner.cookie(),
                owner.orgId(), null, null)).andExpect(status().isOk()).andReturn());
        java.util.List<String> keys = new java.util.ArrayList<>();
        list.forEach(c -> keys.add(c.get("key").asText()));
        return keys;
    }

    private java.util.List<String> permissions(Owner owner) throws Exception {
        JsonNode data = data(mvc.perform(withContext(get("/api/v1/me/permissions"), owner.cookie(), owner.orgId(), null, null))
                .andExpect(status().isOk()).andReturn());
        java.util.List<String> codes = new java.util.ArrayList<>();
        data.get("permissions").forEach(p -> codes.add(p.asText()));
        return codes;
    }
}
