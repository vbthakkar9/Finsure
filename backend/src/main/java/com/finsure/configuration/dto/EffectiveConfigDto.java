package com.finsure.configuration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.configuration.ConfigDefinition;
import com.finsure.configuration.ConfigScope;
import com.finsure.configuration.ResolvedConfig;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record EffectiveConfigDto(String key, String moduleCode, String category, String name, String description,
                                 String dataType, JsonNode allowedValues, BigDecimal minValue, BigDecimal maxValue,
                                 List<ConfigScope> allowedScopes, boolean userOverridable, boolean sensitive,
                                 JsonNode defaultValue, JsonNode value, ConfigScope source, UUID sourceId) {

    public static EffectiveConfigDto of(ConfigDefinition d, ResolvedConfig r) {
        return new EffectiveConfigDto(d.key(), d.moduleCode(), d.category(), d.name(), d.description(), d.dataType(),
                d.allowedValues(), d.minValue(), d.maxValue(), d.allowedScopes().stream().sorted().toList(),
                d.userOverridable(), d.sensitive(), d.defaultValue(), r.value(), r.source(), r.sourceId());
    }
}
