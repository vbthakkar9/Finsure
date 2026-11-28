package com.finsure.user;

import com.finsure.config.FinsureProperties;
import com.finsure.security.authentication.PasswordPolicy;
import com.finsure.user.entity.User;
import com.finsure.user.entity.UserProfile;
import com.finsure.user.repository.UserProfileRepository;
import com.finsure.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Locale;

/**
 * Creates the first SaaS platform administrator from FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL /
 * FINSURE_BOOTSTRAP_PLATFORM_ADMIN_PASSWORD when no platform administrator exists yet.
 * Nothing is created when those variables are not set.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PlatformAdminBootstrap implements ApplicationRunner {

    private final FinsureProperties properties;
    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String email = properties.getBootstrap().getPlatformAdminEmail();
        String password = properties.getBootstrap().getPlatformAdminPassword();
        if (!StringUtils.hasText(email) || !StringUtils.hasText(password) || userRepository.existsByPlatformAdminTrue()) {
            return;
        }
        passwordPolicy.validate(password);
        User user = userRepository.findByEmailIgnoreCase(email).orElseGet(User::new);
        user.setEmail(email.trim().toLowerCase(Locale.ROOT));
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setPasswordChangedAt(Instant.now());
        user.setPlatformAdmin(true);
        user = userRepository.saveAndFlush(user);
        if (profileRepository.findByUserId(user.getId()).isEmpty()) {
            UserProfile profile = new UserProfile();
            profile.setUserId(user.getId());
            profile.setFullName("Platform Administrator");
            profileRepository.save(profile);
        }
        log.info("Platform administrator {} created from bootstrap configuration", user.getEmail());
    }
}
