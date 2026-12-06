package com.finsure.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Platform console email screen: status, list without bodies, filters, resend, cancel, test email, audit. */
class PlatformEmailIT extends AbstractIntegrationTest {

    private UUID failed;
    private UUID pending;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM email_outbox");
        failed = jdbc.queryForObject("""
                INSERT INTO email_outbox (recipient, subject, body, status, attempts, last_error)
                VALUES ('failed@pharma.test', 'Your Finsure account', 'setup-password?token=SECRET1', 'FAILED', 6, '535 Authentication failed')
                RETURNING id""", UUID.class);
        pending = jdbc.queryForObject("""
                INSERT INTO email_outbox (recipient, subject, body, next_attempt_at)
                VALUES ('later@pharma.test', 'Invitation', 'accept?token=SECRET2', now() + interval '1 hour') RETURNING id""", UUID.class);
        jdbc.update("INSERT INTO email_outbox (recipient, subject, body, status, sent_at) VALUES ('ok@pharma.test', 'Reset', 'x', 'SENT', now())");
    }

    @Test
    void onlyPlatformAdministratorsSeeEmails() throws Exception {
        Owner owner = registerOwner("Mail Snoop Pharma");
        mvc.perform(get("/api/v1/platform/emails").cookie(owner.cookie())).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/platform/emails/test").cookie(owner.cookie())
                .contentType(MediaType.APPLICATION_JSON).content("{\"to\":\"x@pharma.test\"}")).andExpect(status().isForbidden());
    }

    @Test
    void listsWithoutBodiesFiltersAndReportsStatus() throws Exception {
        String page = mvc.perform(get("/api/v1/platform/emails").cookie(platformAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalItems", is(3)))
                .andReturn().getResponse().getContentAsString();
        assertThat(page).doesNotContain("SECRET1").doesNotContain("SECRET2").doesNotContain("\"body\"");

        mvc.perform(get("/api/v1/platform/emails").param("status", "FAILED").cookie(platformAdmin()))
                .andExpect(jsonPath("$.data.totalItems", is(1)))
                .andExpect(jsonPath("$.data.items[0].recipient", is("failed@pharma.test")))
                .andExpect(jsonPath("$.data.items[0].lastError", is("535 Authentication failed")));
        mvc.perform(get("/api/v1/platform/emails").param("q", "INVITATION").cookie(platformAdmin()))
                .andExpect(jsonPath("$.data.totalItems", is(1)));
        mvc.perform(get("/api/v1/platform/emails").param("status", "NOPE").cookie(platformAdmin()))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/v1/platform/emails/status").cookie(platformAdmin()))
                .andExpect(jsonPath("$.data.transport", is("log")))
                .andExpect(jsonPath("$.data.counts.FAILED", is(1)))
                .andExpect(jsonPath("$.data.counts.PENDING", is(1)))
                .andExpect(jsonPath("$.data.counts.SENT", is(1)));
        mvc.perform(get("/api/v1/platform/dashboard").cookie(platformAdmin()))
                .andExpect(jsonPath("$.data.failedEmails", is(1)));
    }

    @Test
    void resendCancelAndTestEmailAreAudited() throws Exception {
        mvc.perform(post("/api/v1/platform/emails/" + failed + "/resend").cookie(platformAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("PENDING")))
                .andExpect(jsonPath("$.data.attempts", is(0)));
        mvc.perform(post("/api/v1/platform/emails/" + failed + "/resend").cookie(platformAdmin()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code", is("INVALID_STATUS")));

        mvc.perform(post("/api/v1/platform/emails/" + pending + "/cancel").cookie(platformAdmin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status", is("CANCELLED")));
        mvc.perform(post("/api/v1/platform/emails/" + pending + "/cancel").cookie(platformAdmin()))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/platform/emails/" + UUID.randomUUID() + "/cancel").cookie(platformAdmin()))
                .andExpect(status().isNotFound());

        JsonNode result = data(mvc.perform(post("/api/v1/platform/emails/test").cookie(platformAdmin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"to\":\"admin-check@pharma.test\"}"))
                .andExpect(status().isOk()).andReturn());
        assertThat(result.get("sent").asBoolean()).isTrue();
        mvc.perform(post("/api/v1/platform/emails/test").cookie(platformAdmin())
                .contentType(MediaType.APPLICATION_JSON).content("{\"to\":\"not-an-email\"}")).andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE action = 'EMAIL_RESENT' AND entity_id = ?", Long.class, failed)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE action = 'EMAIL_CANCELLED' AND entity_id = ?", Long.class, pending)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_logs WHERE action = 'EMAIL_TEST_SENT' AND details->>'recipient' = 'admin-check@pharma.test'",
                Long.class)).isEqualTo(1);
    }
}
