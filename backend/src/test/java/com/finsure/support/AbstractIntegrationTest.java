package com.finsure.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.common.validation.IndianTaxIds;
import com.finsure.notification.NotificationSender;
import jakarta.servlet.http.Cookie;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Base class for integration tests. One shared Spring context runs against the local
 * PostgreSQL test database (schema rebuilt by Flyway at context start). Tests isolate their
 * data by creating fresh tenants/users with unique emails instead of truncating tables.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestFlywayConfig.class)
public abstract class AbstractIntegrationTest {

    public static final String PASSWORD = "Secret123";
    public static final String COOKIE = "FINSURE_SESSION";

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper json;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected PasswordEncoder passwordEncoder;

    /** Captures outgoing emails (e.g. password reset links). */
    @MockitoBean
    protected NotificationSender notificationSender;

    protected record Owner(String email, UUID userId, UUID orgId, UUID companyId, UUID storeId, Cookie cookie) {
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.finsure.local";
    }

    /** A structurally valid GSTIN with correct check digit for the given state and PAN. */
    protected static String gstin(String stateCode, String pan) {
        String first14 = stateCode + pan + "1Z";
        return first14 + IndianTaxIds.gstinCheckDigit(first14);
    }

    protected static String randomPan() {
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        StringBuilder sb = new StringBuilder();
        java.util.Random r = new java.util.Random();
        for (int i = 0; i < 5; i++) {
            sb.append(letters.charAt(r.nextInt(26)));
        }
        sb.append(String.format("%04d", r.nextInt(10000)));
        sb.append(letters.charAt(r.nextInt(26)));
        return sb.toString();
    }

    private static Cookie platformAdminCookie;

    /** A platform administrator session shared by the tests (created on first use). */
    protected Cookie platformAdmin() throws Exception {
        if (platformAdminCookie == null) {
            String email = uniqueEmail("platform-root");
            UUID id = createUser(email);
            jdbc.update("UPDATE users SET is_platform_admin = TRUE WHERE id = ?", id);
            platformAdminCookie = login(email, PASSWORD);
        }
        return platformAdminCookie;
    }

    /** The seeded TRIAL plan (limits: 1 organization, 3 companies, 5 stores, 15 users). */
    protected UUID testPlanId() {
        return jdbc.queryForObject("SELECT id FROM subscription_plans WHERE code = 'TRIAL'", UUID.class);
    }

    /**
     * Creates a tenant through the platform console API (subscription for the next 30 days), lets
     * the new owner choose a password through the emailed setup link, and returns the owner's
     * session and first store.
     */
    protected Owner registerOwner(String businessName) throws Exception {
        String email = uniqueEmail("owner");
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("businessName", businessName);
        body.put("ownerEmail", email);
        body.put("ownerFullName", "Owner of " + businessName);
        body.put("storeName", businessName + " Main");
        body.put("storeCity", "Ahmedabad");
        body.put("storeStateCode", "24");
        body.put("storePincode", "380001");
        body.put("planId", testPlanId());
        body.put("startDate", java.time.LocalDate.now().minusDays(1).toString());
        body.put("endDate", java.time.LocalDate.now().plusDays(30).toString());
        mvc.perform(post("/api/v1/platform/tenants").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isCreated());
        MvcResult result = completeAccountSetup(lastEmailToken(email), PASSWORD);
        Cookie cookie = sessionCookie(result);
        JsonNode data = data(result);
        UUID userId = UUID.fromString(data.get("userId").asText());
        UUID orgId = UUID.fromString(data.get("organizations").get(0).get("id").asText());
        UUID companyId = jdbc.queryForObject("SELECT id FROM companies WHERE organization_id = ?", UUID.class, orgId);
        UUID storeId = jdbc.queryForObject("SELECT id FROM stores WHERE organization_id = ?", UUID.class, orgId);
        return new Owner(email, userId, orgId, companyId, storeId, cookie);
    }

    protected MvcResult completeAccountSetup(String token, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/account-setup/complete").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
    }

    /** Ends the tenant's current subscription period (it ended a minute ago). */
    protected void endSubscription(UUID orgId) {
        jdbc.update("""
                UPDATE tenant_subscriptions SET ends_at = now() - interval '1 minute',
                       starts_at = LEAST(starts_at, now() - interval '2 days')
                WHERE tenant_id = (SELECT tenant_id FROM organizations WHERE id = ?)""", orgId);
    }

    protected Cookie login(String email, String password) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return sessionCookie(result);
    }

    /** Creates an active user directly in the database (user management APIs arrive in Phase 2). */
    protected UUID createUser(String email) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO users (email, password_hash, status) VALUES (?, ?, 'ACTIVE') RETURNING id""",
                UUID.class, email, passwordEncoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_profiles (user_id, full_name) VALUES (?, ?)", id, "User " + email);
        return id;
    }

    protected void addOrgMember(UUID tenantId, UUID orgId, UUID userId) {
        jdbc.update("""
                INSERT INTO organization_members (tenant_id, organization_id, user_id, status, joined_at)
                VALUES (?, ?, ?, 'ACTIVE', now())""", tenantId, orgId, userId);
    }

    protected void assignStoreRole(UUID tenantId, UUID storeId, UUID userId, String roleCode) {
        jdbc.update("""
                INSERT INTO store_members (tenant_id, store_id, user_id, status) VALUES (?, ?, ?, 'ACTIVE')
                ON CONFLICT (store_id, user_id) DO NOTHING""", tenantId, storeId, userId);
        jdbc.update("""
                INSERT INTO user_store_roles (tenant_id, store_id, user_id, role_id)
                SELECT ?, ?, ?, id FROM roles WHERE code = ? AND is_system""", tenantId, storeId, userId, roleCode);
    }

    protected void assignCompanyRole(UUID tenantId, UUID companyId, UUID userId, String roleCode) {
        jdbc.update("""
                INSERT INTO company_members (tenant_id, company_id, user_id, status) VALUES (?, ?, ?, 'ACTIVE')
                ON CONFLICT (company_id, user_id) DO NOTHING""", tenantId, companyId, userId);
        jdbc.update("""
                INSERT INTO user_company_roles (tenant_id, company_id, user_id, role_id)
                SELECT ?, ?, ?, id FROM roles WHERE code = ? AND is_system""", tenantId, companyId, userId, roleCode);
    }

    protected void assignOrgRole(UUID tenantId, UUID orgId, UUID userId, String roleCode) {
        jdbc.update("""
                INSERT INTO user_roles (tenant_id, organization_id, user_id, role_id)
                SELECT ?, ?, ?, id FROM roles WHERE code = ? AND is_system""", tenantId, orgId, userId, roleCode);
    }

    protected UUID systemRoleId(String code) {
        return jdbc.queryForObject("SELECT id FROM roles WHERE code = ? AND is_system", UUID.class, code);
    }

    /** Creates an active member with the given organization-level system role and logs them in. */
    protected Cookie orgMemberWithRole(Owner owner, String roleCode, String emailPrefix) throws Exception {
        String email = uniqueEmail(emailPrefix);
        UUID user = createUser(email);
        UUID tenant = tenantOf(owner.orgId());
        addOrgMember(tenant, owner.orgId(), user);
        assignOrgRole(tenant, owner.orgId(), user, roleCode);
        return login(email, PASSWORD);
    }

    /** The token from the most recent email sent to the address (invitation or reset link). */
    protected String lastEmailToken(String email) {
        org.mockito.ArgumentCaptor<String> body = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(notificationSender, org.mockito.Mockito.atLeastOnce())
                .sendEmail(org.mockito.ArgumentMatchers.eq(email), org.mockito.ArgumentMatchers.anyString(), body.capture());
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("token=([A-Za-z0-9_-]+)")
                .matcher(body.getAllValues().get(body.getAllValues().size() - 1));
        if (!m.find()) {
            throw new AssertionError("No token in email");
        }
        return m.group(1);
    }

    /** Invites an email through the API and returns the token from the captured email. */
    protected String invite(Owner owner, String email, String roleCode, String scopeType, UUID scopeId) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("email", email);
        body.put("fullName", "Invited " + email);
        body.put("roleId", systemRoleId(roleCode));
        body.put("scopeType", scopeType);
        body.put("scopeId", scopeId);
        mvc.perform(withContext(post("/api/v1/invitations"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isCreated());
        return lastEmailToken(email);
    }

    /** Accepts an invitation as a new user; returns the new session cookie. */
    protected Cookie acceptAsNewUser(String token) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/invitations/accept").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "fullName", "New Member", "password", PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return sessionCookie(result);
    }

    protected UUID userIdOf(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE lower(email) = lower(?)", UUID.class, email);
    }

    protected UUID tenantOf(UUID orgId) {
        return jdbc.queryForObject("SELECT tenant_id FROM organizations WHERE id = ?", UUID.class, orgId);
    }

    /** Creates an additional store for the owner through the API and returns its id. */
    protected UUID createStore(Owner owner, UUID companyId, String name, boolean warehouseEnabled) throws Exception {
        Map<String, Object> store = new java.util.HashMap<>();
        store.put("name", name);
        store.put("city", "Surat");
        store.put("stateCode", "24");
        store.put("warehouseEnabled", warehouseEnabled);
        MvcResult result = mvc.perform(withContext(post("/api/v1/stores"), owner.cookie(), owner.orgId(), null, null)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("companyId", companyId, "store", store))))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(data(result).get("id").asText());
    }

    protected static MockHttpServletRequestBuilder withContext(MockHttpServletRequestBuilder builder, Cookie cookie,
                                                               UUID orgId, UUID companyId, UUID storeId) {
        if (cookie != null) {
            builder.cookie(cookie);
        }
        if (orgId != null) {
            builder.header("X-Organization-Id", orgId.toString());
        }
        if (companyId != null) {
            builder.header("X-Company-Id", companyId.toString());
        }
        if (storeId != null) {
            builder.header("X-Store-Id", storeId.toString());
        }
        return builder;
    }

    protected JsonNode data(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString()).get("data");
    }

    protected JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    protected static Cookie sessionCookie(MvcResult result) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            if (header.startsWith(COOKIE + "=")) {
                String value = header.substring(COOKIE.length() + 1, header.indexOf(';') > 0 ? header.indexOf(';') : header.length());
                return new Cookie(COOKIE, value);
            }
        }
        Cookie cookie = result.getResponse().getCookie(COOKIE);
        if (cookie == null) {
            throw new AssertionError("No session cookie in response");
        }
        return cookie;
    }
}
