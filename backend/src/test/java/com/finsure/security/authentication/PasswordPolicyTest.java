package com.finsure.security.authentication;

import com.finsure.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyTest {

    @Test
    void enforcesLengthAndMix() {
        assertThatCode(() -> PasswordPolicy.check("Secret123", 8, true)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PasswordPolicy.check("Sec12", 8, true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PasswordPolicy.check("onlyletters", 8, true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PasswordPolicy.check("12345678", 8, true)).isInstanceOf(BusinessException.class);
        assertThatCode(() -> PasswordPolicy.check("onlyletters", 8, false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PasswordPolicy.check("a1".repeat(40), 8, true)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> PasswordPolicy.check(null, 8, true)).isInstanceOf(BusinessException.class);
    }
}
