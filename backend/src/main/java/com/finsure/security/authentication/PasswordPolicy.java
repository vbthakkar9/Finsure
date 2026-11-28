package com.finsure.security.authentication;

import com.finsure.common.exception.BusinessException;
import com.finsure.configuration.ConfigChain;
import com.finsure.configuration.ConfigurationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Password rules from the configuration engine (security.* keys, platform scope). */
@Component
@RequiredArgsConstructor
public class PasswordPolicy {

    static final int MAX_LENGTH = 72; // BCrypt only uses the first 72 bytes

    private final ConfigurationService configurationService;

    public void validate(String password) {
        int minLength = configurationService.getInt("security.password_min_length", ConfigChain.PLATFORM);
        boolean requireMixed = configurationService.getBoolean("security.password_require_mixed", ConfigChain.PLATFORM);
        check(password, minLength, requireMixed);
    }

    static void check(String password, int minLength, boolean requireMixed) {
        if (password == null || password.length() < minLength) {
            throw BusinessException.badRequest("WEAK_PASSWORD", "Password must be at least " + minLength + " characters");
        }
        if (password.length() > MAX_LENGTH) {
            throw BusinessException.badRequest("WEAK_PASSWORD", "Password must be at most " + MAX_LENGTH + " characters");
        }
        if (requireMixed && (password.chars().noneMatch(Character::isLetter) || password.chars().noneMatch(Character::isDigit))) {
            throw BusinessException.badRequest("WEAK_PASSWORD", "Password must contain both letters and digits");
        }
    }
}
