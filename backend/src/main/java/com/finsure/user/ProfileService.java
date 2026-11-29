package com.finsure.user;

import com.finsure.common.exception.BusinessException;
import com.finsure.common.web.ClientInfo;
import com.finsure.security.authentication.LoginAuditService;
import com.finsure.security.authentication.LoginEventType;
import com.finsure.security.authentication.PasswordPolicy;
import com.finsure.security.principal.FinsurePrincipal;
import com.finsure.security.session.SessionService;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserProfile;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;

/** Self-service profile and password changes for the authenticated user. */
@Service
@RequiredArgsConstructor
public class ProfileService {

    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final SessionService sessionService;
    private final LoginAuditService loginAuditService;

    public record UpdateProfileRequest(@NotBlank @Size(max = 200) String fullName, @Size(max = 20) String mobile) {
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 128) String currentPassword,
                                        @NotBlank @Size(max = 128) String newPassword) {
    }

    @Transactional
    public void updateProfile(FinsurePrincipal principal, UpdateProfileRequest request) {
        UserProfile profile = profileRepository.findByUserId(principal.userId()).orElseGet(() -> {
            UserProfile p = new UserProfile();
            p.setUserId(principal.userId());
            return p;
        });
        profile.setFullName(request.fullName().trim());
        profile.setMobile(StringUtils.hasText(request.mobile()) ? request.mobile().trim() : null);
        profileRepository.save(profile);
    }

    /** Changes the password and ends the user's other sessions (the current one stays). */
    @Transactional
    public int changePassword(FinsurePrincipal principal, ChangePasswordRequest request) {
        User user = userRepository.findById(principal.userId()).orElseThrow(() -> BusinessException.notFound("User"));
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_CURRENT_PASSWORD", "The current password is not correct");
        }
        if (request.currentPassword().equals(request.newPassword())) {
            throw BusinessException.badRequest("PASSWORD_UNCHANGED", "Choose a password different from the current one");
        }
        passwordPolicy.validate(request.newPassword());
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setPasswordChangedAt(Instant.now());
        userRepository.save(user);
        int revoked = sessionService.revokeAll(user.getId(), principal.sessionId());
        ClientInfo client = ClientInfo.current();
        loginAuditService.record(user.getId(), user.getEmail(), LoginEventType.PASSWORD_CHANGED,
                revoked > 0 ? "SESSIONS_REVOKED:" + revoked : null, null, client.ipAddress(), client.userAgent());
        return revoked;
    }
}
