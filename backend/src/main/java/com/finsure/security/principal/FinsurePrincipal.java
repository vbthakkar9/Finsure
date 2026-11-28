package com.finsure.security.principal;

import java.security.Principal;
import java.util.UUID;

/**
 * Authenticated identity for the current request. It carries the identity only, never
 * permissions. Authorization always queries the database.
 */
public record FinsurePrincipal(UUID userId, String email, String sessionId) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }
}
