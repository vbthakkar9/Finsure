package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

public record ConfigDefinition(
        UUID id,
        String key,
        String moduleCode,
        String category,
        String name,
        String description,
        String dataType,
        JsonNode allowedValues,
        BigDecimal minValue,
        BigDecimal maxValue,
        String validationRegex,
        JsonNode defaultValue,
        Set<ConfigScope> allowedScopes,
        boolean userOverridable,
        boolean sensitive,
        String requiredPermission,
        int displayOrder) {

    public boolean allows(ConfigScope scope) {
        return allowedScopes.contains(scope) && (scope != ConfigScope.USER || userOverridable);
    }
}
