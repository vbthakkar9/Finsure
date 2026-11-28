package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.common.exception.BusinessException;

import java.math.BigDecimal;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

/** Validates a candidate value against its definition's data type and constraints. */
public final class ConfigValueValidator {

    private ConfigValueValidator() {
    }

    public static void validate(ConfigDefinition def, JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            throw invalid(def, "a value is required");
        }
        switch (def.dataType()) {
            case "STRING" -> {
                if (!value.isTextual()) {
                    throw invalid(def, "must be text");
                }
                if (value.textValue().length() > 1000) {
                    throw invalid(def, "is too long");
                }
                if (def.validationRegex() != null && !Pattern.matches(def.validationRegex(), value.textValue())) {
                    throw invalid(def, "has an invalid format");
                }
            }
            case "INTEGER" -> {
                if (!value.isIntegralNumber()) {
                    throw invalid(def, "must be a whole number");
                }
                checkRange(def, value.decimalValue());
            }
            case "DECIMAL" -> {
                if (!value.isNumber()) {
                    throw invalid(def, "must be a number");
                }
                checkRange(def, value.decimalValue());
            }
            case "BOOLEAN" -> {
                if (!value.isBoolean()) {
                    throw invalid(def, "must be true or false");
                }
            }
            case "ENUM" -> {
                if (!value.isTextual() || def.allowedValues() == null || !def.allowedValues().isArray()
                        || StreamSupport.stream(def.allowedValues().spliterator(), false)
                        .noneMatch(v -> v.asText().equals(value.textValue()))) {
                    throw invalid(def, "must be one of " + def.allowedValues());
                }
            }
            case "JSON" -> {
                if (!value.isContainerNode()) {
                    throw invalid(def, "must be a JSON object or array");
                }
            }
            default -> throw invalid(def, "has an unsupported type");
        }
    }

    private static void checkRange(ConfigDefinition def, BigDecimal number) {
        if (def.minValue() != null && number.compareTo(def.minValue()) < 0) {
            throw invalid(def, "must be at least " + def.minValue().stripTrailingZeros().toPlainString());
        }
        if (def.maxValue() != null && number.compareTo(def.maxValue()) > 0) {
            throw invalid(def, "must be at most " + def.maxValue().stripTrailingZeros().toPlainString());
        }
    }

    private static BusinessException invalid(ConfigDefinition def, String reason) {
        return BusinessException.badRequest("INVALID_CONFIG_VALUE", def.name() + " " + reason);
    }
}
