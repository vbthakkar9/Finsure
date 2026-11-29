package com.finsure.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.common.api.ApiError;
import com.finsure.common.api.ApiResponse;
import com.finsure.common.web.RequestIdFilter;
import com.finsure.security.principal.FinsureAuthentication;
import com.finsure.security.principal.FinsurePrincipal;
import com.finsure.security.session.SessionAttributes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Custom session-based authentication filter.
 *
 * <ol>
 *   <li>Intercepts every request (public endpoints are allowed through without identity).</li>
 *   <li>Reads the session identified by the session cookie. Spring Session's repository filter,
 *       which runs before this one, resolves the cookie to the JDBC-backed session.</li>
 *   <li>Validates that the session exists and is not expired in the server-side store.</li>
 *   <li>Verifies that the session carries an authenticated user id.</li>
 *   <li>Checks in the database that the user account still exists and is ACTIVE.</li>
 *   <li>Populates the SecurityContext with a {@link FinsurePrincipal}. The principal has no authorities.</li>
 *   <li>Continues the chain when authentication succeeds.</li>
 *   <li>Rejects unauthenticated protected requests with HTTP 401.</li>
 *   <li>Clears the SecurityContext after the request.</li>
 * </ol>
 */
@Slf4j
public class SessionAuthenticationFilter extends OncePerRequestFilter {

    /** Endpoints reachable without an authenticated session. Everything else is protected. */
    public static final List<String> PUBLIC_PATHS = List.of(
            "/api/v1/auth/login",
            "/api/v1/auth/account-setup/preview",
            "/api/v1/auth/account-setup/complete",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/reset-password",
            "/api/v1/invitations/preview",
            "/api/v1/invitations/accept",
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info",
            "/v3/api-docs",
            "/v3/api-docs/**",
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/error");

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public SessionAuthenticationFilter(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            boolean publicPath = isPublic(request);
            AuthResult result = authenticate(request);

            if (result.principal() != null) {
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(new FinsureAuthentication(result.principal()));
                SecurityContextHolder.setContext(context);
            } else if (!publicPath) {
                writeUnauthorized(response, result.errorCode());
                return;
            }
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private AuthResult authenticate(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return AuthResult.fail("UNAUTHENTICATED");
        }
        Object rawUserId = session.getAttribute(SessionAttributes.USER_ID);
        if (!(rawUserId instanceof String userIdText)) {
            return AuthResult.fail("UNAUTHENTICATED");
        }
        UUID userId;
        try {
            userId = UUID.fromString(userIdText);
        } catch (IllegalArgumentException e) {
            session.invalidate();
            return AuthResult.fail("UNAUTHENTICATED");
        }

        List<UserRow> rows = jdbcTemplate.query("SELECT email, status FROM users WHERE id = ?",
                (rs, i) -> new UserRow(rs.getString("email"), rs.getString("status")), userId);
        if (rows.isEmpty() || !"ACTIVE".equals(rows.get(0).status())) {
            log.info("Rejecting session for missing or inactive user {}", userId);
            session.invalidate();
            return AuthResult.fail("ACCOUNT_INACTIVE");
        }
        return AuthResult.ok(new FinsurePrincipal(userId, rows.get(0).email(), session.getId()));
    }

    private boolean isPublic(HttpServletRequest request) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true; // CORS pre-flight; handled by the CORS filter
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        for (String pattern : PUBLIC_PATHS) {
            if (MATCHER.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    private void writeUnauthorized(HttpServletResponse response, String code) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiError error = new ApiError(code, "Authentication required", List.of(), MDC.get(RequestIdFilter.MDC_KEY));
        objectMapper.writeValue(response.getOutputStream(), ApiResponse.fail(error));
    }

    private record UserRow(String email, String status) {
    }

    private record AuthResult(FinsurePrincipal principal, String errorCode) {
        static AuthResult ok(FinsurePrincipal p) {
            return new AuthResult(p, null);
        }

        static AuthResult fail(String code) {
            return new AuthResult(null, code);
        }
    }
}
