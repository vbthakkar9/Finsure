package com.finsure.configuration;

import com.finsure.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** expectedVersion semantics of configuration writes. */
class ConfigVersionCheckTest {

    @Test
    void noExpectationSkipsTheCheck() {
        assertThatCode(() -> ConfigurationService.checkVersion(null, null)).doesNotThrowAnyException();
        assertThatCode(() -> ConfigurationService.checkVersion(null, 7L)).doesNotThrowAnyException();
    }

    @Test
    void minusOneMeansNoOverrideExisted() {
        assertThatCode(() -> ConfigurationService.checkVersion(-1L, null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigurationService.checkVersion(-1L, 0L)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("changed by someone else");
    }

    @Test
    void versionMustMatchTheStoredOverride() {
        assertThatCode(() -> ConfigurationService.checkVersion(3L, 3L)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigurationService.checkVersion(2L, 3L)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ConfigurationService.checkVersion(0L, null)).isInstanceOf(BusinessException.class);
    }
}
