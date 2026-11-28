package com.finsure.configuration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.configuration.ConfigScope;
import com.finsure.configuration.ConfigurationRepository;

import java.time.Instant;
import java.util.UUID;

public record ConfigValueDto(String key, ConfigScope scope, UUID scopeId, JsonNode value, long version,
                             Instant updatedAt, UUID updatedBy) {

    public static ConfigValueDto of(ConfigurationRepository.StoredValue v) {
        return new ConfigValueDto(v.key(), v.scope(), v.scopeId(), v.value(), v.version(), v.updatedAt(), v.updatedBy());
    }
}
