package com.finsure.configuration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.finsure.configuration.ConfigScope;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Responses of the configuration administration API. */
public final class ConfigAdminDtos {

    private ConfigAdminDtos() {
    }

    /** The effective configuration as seen at one explicit level (organization, company, store or platform). */
    public record ScopeView(ConfigScope scope, UUID scopeId, String scopeName, List<AdminItem> items) {
    }

    /**
     * One setting at the viewed level.
     *
     * @param settableHere  the definition allows overrides at the viewed level
     * @param overriddenHere a value is stored at exactly the viewed level
     * @param version        version of the value stored at the viewed level (null = none), sent back as expectedVersion
     * @param canEdit        the current user holds the definition's permission at the viewed level
     */
    public record AdminItem(String key, String moduleCode, String category, String name, String description,
                            String dataType, JsonNode allowedValues, BigDecimal minValue, BigDecimal maxValue,
                            List<ConfigScope> allowedScopes, boolean userOverridable, boolean sensitive,
                            JsonNode defaultValue, JsonNode value, ConfigScope source, UUID sourceId,
                            boolean settableHere, boolean overriddenHere, Long version, boolean canEdit) {
    }

    /** Value stored at one level of the inheritance chain. */
    public record ChainLevel(ConfigScope scope, UUID scopeId, String scopeName, boolean allowed, JsonNode value,
                             Instant updatedAt, String updatedBy, boolean winner) {
    }

    /** Inheritance breakdown of one key, most general level first. winner = null means the default applies. */
    public record ChainView(String key, String name, JsonNode defaultValue, JsonNode effectiveValue,
                            ConfigScope winner, List<ChainLevel> levels) {
    }

    public record HistoryEntry(UUID id, Instant at, String action, String key, String settingName, ConfigScope scope,
                               UUID scopeId, String scopeName, JsonNode before, JsonNode after, String actorName) {
    }
}
