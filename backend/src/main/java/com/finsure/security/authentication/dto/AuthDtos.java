package com.finsure.security.authentication.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request/response DTOs of the authentication API. */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 128) String password) {
    }

    public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    public record ResetPasswordRequest(
            @NotBlank @Size(max = 200) String token,
            @NotBlank @Size(max = 128) String newPassword) {
    }

    public record OrganizationMembership(UUID id, String name, boolean owner) {
    }

    public record MeResponse(UUID userId, String email, String fullName, String mobile, boolean platformAdmin,
                             List<OrganizationMembership> organizations) {
    }

    public record SessionStatusResponse(boolean authenticated, UUID userId, Instant createdAt, Instant lastAccessedAt,
                                        Instant expiresAt, int maxInactiveSeconds) {
    }
}
