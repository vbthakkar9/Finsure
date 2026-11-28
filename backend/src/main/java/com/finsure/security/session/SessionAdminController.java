package com.finsure.security.session;

import com.finsure.authorization.AuthorizedContext;
import com.finsure.authorization.BusinessContextResolver;
import com.finsure.authorization.CommonAuthorizationService;
import com.finsure.common.api.ApiResponse;
import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import com.finsure.security.authentication.LoginAuditService;
import com.finsure.security.authentication.LoginEventType;
import com.finsure.security.principal.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Administrative session management. Allowed for platform administrators, or for holders of
 * USER_SESSION_REVOKE in the selected organization when the target user is a member of it.
 */
@Tag(name = "Session administration")
@RestController
@RequestMapping("/api/v1/admin/users/{userId}/sessions")
@RequiredArgsConstructor
public class SessionAdminController {

    private final SessionService sessionService;
    private final CommonAuthorizationService authorizationService;
    private final BusinessContextResolver contextResolver;
    private final LoginAuditService loginAuditService;
    private final JdbcTemplate jdbc;

    @Operation(summary = "List a user's active sessions")
    @GetMapping
    public ApiResponse<List<SessionInfo>> list(@PathVariable UUID userId) {
        authorize(userId);
        return ApiResponse.ok(sessionService.listForUser(userId, null));
    }

    @Operation(summary = "Revoke all sessions of a user")
    @DeleteMapping
    public ApiResponse<Map<String, Integer>> revokeAll(@PathVariable UUID userId) {
        authorize(userId);
        String own = SecurityUtils.currentPrincipal().map(p -> p.sessionId()).orElse(null);
        int revoked = sessionService.revokeAll(userId, userId.equals(SecurityUtils.currentUserId()) ? own : null);
        audit(userId, "ALL:" + revoked);
        return ApiResponse.ok(Map.of("revoked", revoked));
    }

    @Operation(summary = "Revoke one session of a user by its handle")
    @DeleteMapping("/{handle}")
    public ApiResponse<Void> revoke(@PathVariable UUID userId, @PathVariable String handle) {
        authorize(userId);
        if (!sessionService.revoke(userId, handle)) {
            throw BusinessException.notFound("Session");
        }
        audit(userId, handle);
        return ApiResponse.ok();
    }

    private void authorize(UUID targetUserId) {
        if (authorizationService.isPlatformAdmin(SecurityContextHolder.getContext().getAuthentication())) {
            return;
        }
        AuthorizedContext ctx = contextResolver.resolveOrganization(SecurityUtils.currentUserId());
        authorizationService.require(ctx, "USER_SESSION_REVOKE");
        Boolean member = jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM organization_members WHERE organization_id = ? AND user_id = ?)""",
                Boolean.class, ctx.organizationId(), targetUserId);
        if (!Boolean.TRUE.equals(member)) {
            throw new AccessDeniedException("User is not a member of this organization");
        }
    }

    private void audit(UUID userId, String ref) {
        ClientInfo client = ClientInfo.current();
        loginAuditService.record(userId, null, LoginEventType.SESSION_REVOKED, "BY:" + SecurityUtils.currentUserId(),
                ref.length() > 64 ? ref.substring(0, 64) : ref, client.ipAddress(), client.userAgent());
    }
}
