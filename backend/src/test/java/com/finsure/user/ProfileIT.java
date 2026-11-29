package com.finsure.user;

import com.finsure.support.AbstractIntegrationTest;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 2: profile self-service. */
class ProfileIT extends AbstractIntegrationTest {

    @Test
    void updateProfile() throws Exception {
        Owner owner = registerOwner("Profile Pharma");
        mvc.perform(put("/api/v1/me/profile").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("fullName", "Renamed Owner", "mobile", "9876543210"))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie()))
                .andExpect(jsonPath("$.data.fullName", is("Renamed Owner")))
                .andExpect(jsonPath("$.data.mobile", is("9876543210")));
    }

    @Test
    void changePasswordEndsOtherSessionsAndKeepsCurrent() throws Exception {
        Owner owner = registerOwner("Password Pharma");
        Cookie second = login(owner.email(), PASSWORD);

        mvc.perform(post("/api/v1/me/change-password").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("currentPassword", "Wrong1234", "newPassword", "NewSecret456"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code", is("INVALID_CURRENT_PASSWORD")));
        mvc.perform(post("/api/v1/me/change-password").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("currentPassword", PASSWORD, "newPassword", "short"))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/me/change-password").cookie(owner.cookie()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("currentPassword", PASSWORD, "newPassword", "NewSecret456"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionsEnded", is(1)));

        mvc.perform(get("/api/v1/auth/me").cookie(owner.cookie())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").cookie(second)).andExpect(status().isUnauthorized());
        login(owner.email(), "NewSecret456");
    }
}
