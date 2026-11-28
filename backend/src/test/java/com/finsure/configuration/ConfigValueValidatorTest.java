package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.finsure.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigValueValidatorTest {

    private final ObjectMapper om = new ObjectMapper();

    private ConfigDefinition def(String type, String allowed, BigDecimal min, BigDecimal max, String regex) throws Exception {
        JsonNode allowedNode = allowed == null ? null : om.readTree(allowed);
        return new ConfigDefinition(UUID.randomUUID(), "k", "PLATFORM", "GENERAL", "Setting", null, type, allowedNode,
                min, max, regex, om.readTree("null"), EnumSet.of(ConfigScope.PLATFORM), false, false, "CONFIG_MANAGE", 0);
    }

    private JsonNode v(String json) throws Exception {
        return om.readTree(json);
    }

    @Test
    void integerRangeAndType() throws Exception {
        ConfigDefinition d = def("INTEGER", null, BigDecimal.ONE, BigDecimal.TEN, null);
        assertThatCode(() -> ConfigValueValidator.validate(d, v("5"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigValueValidator.validate(d, v("11"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ConfigValueValidator.validate(d, v("0"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ConfigValueValidator.validate(d, v("2.5"))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ConfigValueValidator.validate(d, v("\"5\""))).isInstanceOf(BusinessException.class);
    }

    @Test
    void decimalAllowsFractions() throws Exception {
        ConfigDefinition d = def("DECIMAL", null, BigDecimal.ZERO, new BigDecimal("100"), null);
        assertThatCode(() -> ConfigValueValidator.validate(d, v("12.5"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigValueValidator.validate(d, v("100.01"))).isInstanceOf(BusinessException.class);
    }

    @Test
    void enumMustBeAllowedValue() throws Exception {
        ConfigDefinition d = def("ENUM", "[\"FIFO\",\"WEIGHTED_AVERAGE\"]", null, null, null);
        assertThatCode(() -> ConfigValueValidator.validate(d, v("\"FIFO\""))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigValueValidator.validate(d, v("\"LIFO\""))).isInstanceOf(BusinessException.class);
    }

    @Test
    void stringRegexAndBoolean() throws Exception {
        ConfigDefinition s = def("STRING", null, null, null, "^[A-Z]{3}$");
        assertThatCode(() -> ConfigValueValidator.validate(s, v("\"INR\""))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigValueValidator.validate(s, v("\"inr\""))).isInstanceOf(BusinessException.class);

        ConfigDefinition b = def("BOOLEAN", null, null, null, null);
        assertThatCode(() -> ConfigValueValidator.validate(b, v("false"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigValueValidator.validate(b, v("\"false\""))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> ConfigValueValidator.validate(b, v("null"))).isInstanceOf(BusinessException.class);
    }

    @Test
    void jsonRequiresContainer() throws Exception {
        ConfigDefinition d = def("JSON", null, null, null, null);
        assertThatCode(() -> ConfigValueValidator.validate(d, v("[\"CASH\"]"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> ConfigValueValidator.validate(d, v("\"CASH\""))).isInstanceOf(BusinessException.class);
    }
}
