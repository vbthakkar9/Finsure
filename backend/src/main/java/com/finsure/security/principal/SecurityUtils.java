package com.finsure.security.principal;

import com.finsure.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;

public final class SecurityUtils {

    private SecurityUtils() {
    }

    public static Optional<FinsurePrincipal> currentPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return principalOf(auth);
    }

    public static Optional<FinsurePrincipal> principalOf(Authentication auth) {
        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof FinsurePrincipal p) {
            return Optional.of(p);
        }
        return Optional.empty();
    }

    public static Optional<UUID> currentUserIdOptional() {
        return currentPrincipal().map(FinsurePrincipal::userId);
    }

    public static UUID currentUserId() {
        return currentUserIdOptional()
                .orElseThrow(() -> new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Authentication required"));
    }
}
