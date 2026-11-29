package com.finsure.platform;

import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.security.principal.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Second line of defence for the platform console: every platform service method calls
 * {@link #require()} in addition to the URL rule for {@code /api/v1/platform/**} in SecurityConfig.
 * The check reads {@code users.is_platform_admin} from the database each time.
 */
@Component
@RequiredArgsConstructor
public class PlatformGuard {

    private final CommonAuthorizationService authorizationService;

    /** Returns the current platform administrator's user id, or throws 403. */
    public UUID require() {
        if (!authorizationService.isPlatformAdmin(SecurityContextHolder.getContext().getAuthentication())) {
            throw new AccessDeniedException("Platform administrator required");
        }
        return SecurityUtils.currentUserId();
    }
}
