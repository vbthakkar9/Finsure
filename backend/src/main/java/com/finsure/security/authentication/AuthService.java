package com.finsure.security.authentication;

import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import com.finsure.security.authentication.dto.AuthDtos.LoginRequest;
import com.finsure.security.authentication.dto.AuthDtos.MeResponse;
import com.finsure.security.authentication.dto.AuthDtos.OrganizationMembership;
import com.finsure.security.authentication.dto.AuthDtos.SessionStatusResponse;
import com.finsure.security.principal.FinsurePrincipal;
import com.finsure.security.session.SessionService;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserProfile;
import com.finsure.user.entity.UserStatus;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuthService {

    /** Hash of a random value, compared when the email is unknown so response timing stays similar. */
    private volatile String dummyHash;

    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final PasswordEncoder passwordEncoder;
    private final SessionService sessionService;
    private final LoginAuditService loginAuditService;
    private final ConfigurationService configurationService;
    private final JdbcTemplate jdbc;

    @Transactional
    public MeResponse login(LoginRequest request, HttpServletRequest httpRequest) {
        ClientInfo client = ClientInfo.from(httpRequest);
        String email = request.email().trim();
        Optional<User> found = userRepository.findByEmailIgnoreCase(email);

        if (found.isEmpty()) {
            passwordEncoder.matches(request.password(), dummyHash());
            loginAuditService.record(null, email, LoginEventType.LOGIN_FAILURE, "UNKNOWN_USER", null,
                    client.ipAddress(), client.userAgent());
            throw invalidCredentials();
        }
        User user = found.get();
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            loginAuditService.record(user.getId(), email, LoginEventType.LOGIN_FAILURE, "BAD_PASSWORD", null,
                    client.ipAddress(), client.userAgent());
            throw invalidCredentials();
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            loginAuditService.record(user.getId(), email, LoginEventType.LOGIN_FAILURE, "ACCOUNT_" + user.getStatus(), null,
                    client.ipAddress(), client.userAgent());
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "ACCOUNT_INACTIVE", "This account is not active");
        }

        startSession(user, httpRequest, client);
        return me(user.getId());
    }

    /** Creates the authenticated session for a user (used by login and registration). */
    @Transactional
    public HttpSession startSession(User user, HttpServletRequest httpRequest, ClientInfo client) {
        int timeoutMinutes = configurationService.getInt("security.session_timeout_minutes", ConfigChain.PLATFORM);
        int maxSessions = configurationService.getInt("security.max_concurrent_sessions", ConfigChain.PLATFORM);

        HttpSession session = sessionService.establish(httpRequest, user.getId(), timeoutMinutes * 60,
                client.ipAddress(), client.userAgent());
        sessionService.enforceConcurrentLimit(user.getId(), maxSessions, session.getId());

        // Plain update without the entity version: simultaneous sign-ins of one account must not
        // fail with an optimistic-locking conflict just for recording the time.
        Instant now = Instant.now();
        jdbc.update("UPDATE users SET last_login_at = ? WHERE id = ?", java.sql.Timestamp.from(now), user.getId());
        loginAuditService.record(user.getId(), user.getEmail(), LoginEventType.LOGIN_SUCCESS, null,
                SessionService.handleOf(session.getId()), client.ipAddress(), client.userAgent());
        return session;
    }

    public void logout(HttpServletRequest request, FinsurePrincipal principal) {
        HttpSession session = request.getSession(false);
        ClientInfo client = ClientInfo.from(request);
        if (session != null) {
            loginAuditService.record(principal.userId(), principal.email(), LoginEventType.LOGOUT, null,
                    SessionService.handleOf(session.getId()), client.ipAddress(), client.userAgent());
            session.invalidate();
        }
    }

    @Transactional(readOnly = true)
    public MeResponse me(UUID userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> BusinessException.notFound("User"));
        UserProfile profile = profileRepository.findByUserId(userId).orElse(null);
        List<OrganizationMembership> orgs = jdbc.query("""
                        SELECT o.id, o.name, om.is_owner
                        FROM organization_members om
                        JOIN organizations o ON o.id = om.organization_id AND o.status = 'ACTIVE'
                        JOIN tenants t ON t.id = o.tenant_id AND t.status = 'ACTIVE'
                        WHERE om.user_id = ? AND om.status = 'ACTIVE'
                        ORDER BY om.created_at""",
                (rs, i) -> new OrganizationMembership(rs.getObject("id", UUID.class), rs.getString("name"),
                        rs.getBoolean("is_owner")), userId);
        return new MeResponse(user.getId(), user.getEmail(), profile != null ? profile.getFullName() : null,
                profile != null ? profile.getMobile() : null, user.isPlatformAdmin(), orgs);
    }

    public SessionStatusResponse sessionStatus(HttpServletRequest request, FinsurePrincipal principal) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return new SessionStatusResponse(false, null, null, null, null, 0);
        }
        Instant lastAccess = Instant.ofEpochMilli(session.getLastAccessedTime());
        return new SessionStatusResponse(true, principal.userId(), Instant.ofEpochMilli(session.getCreationTime()),
                lastAccess, lastAccess.plusSeconds(session.getMaxInactiveInterval()), session.getMaxInactiveInterval());
    }

    private String dummyHash() {
        if (dummyHash == null) {
            dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
        }
        return dummyHash;
    }

    private static BusinessException invalidCredentials() {
        return new BusinessException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
    }
}
