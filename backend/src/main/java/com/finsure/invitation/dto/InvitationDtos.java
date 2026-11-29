package com.finsure.invitation.dto;

import com.finsure.authorization.ScopeType;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.UUID;

public final class InvitationDtos {

    private InvitationDtos() {
    }

    public record CreateInvitationRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @Size(max = 200) String fullName,
            @NotNull UUID roleId,
            @NotNull ScopeType scopeType,
            UUID scopeId) {
    }

    public record InvitationDto(UUID id, String email, String fullName, UUID roleId, String roleName, String scopeType,
                                UUID scopeId, String scopeName, String status, Instant expiresAt, String invitedByName,
                                Instant createdAt, Instant acceptedAt) {
    }

    public record TokenRequest(@NotBlank @Size(max = 200) String token) {
    }

    public record InvitationPreview(String email, String fullName, String organizationName, String inviterName,
                                    String roleName, String scopeType, String scopeName, boolean existingAccount,
                                    Instant expiresAt) {
    }

    /**
     * New users choose a password and give their name. Existing users confirm with their
     * current password (the invitation is linked to their account).
     */
    public record AcceptInvitationRequest(
            @NotBlank @Size(max = 200) String token,
            @Size(max = 200) String fullName,
            @Size(max = 20) String mobile,
            @NotBlank @Size(max = 128) String password) {
    }
}
