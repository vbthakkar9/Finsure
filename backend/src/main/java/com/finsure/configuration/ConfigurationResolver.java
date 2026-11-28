package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/**
 * Pure configuration inheritance logic:
 * USER (only if user-overridable) → STORE → COMPANY → ORGANIZATION → PLATFORM → definition default.
 * Values stored at a scope that the definition does not allow are ignored.
 */
public final class ConfigurationResolver {

    /** Most specific first. */
    static final List<ConfigScope> PRECEDENCE = List.of(
            ConfigScope.USER, ConfigScope.STORE, ConfigScope.COMPANY, ConfigScope.ORGANIZATION, ConfigScope.PLATFORM);

    private ConfigurationResolver() {
    }

    /**
     * @param definition   the configuration definition
     * @param chain        scope ids in play
     * @param valuesByScope values stored for this definition at the chain's scopes
     */
    public static ResolvedConfig resolve(ConfigDefinition definition, ConfigChain chain, Map<ConfigScope, JsonNode> valuesByScope) {
        for (ConfigScope scope : PRECEDENCE) {
            if (!definition.allows(scope)) {
                continue;
            }
            if (scope != ConfigScope.PLATFORM && chain.idFor(scope) == null) {
                continue;
            }
            JsonNode value = valuesByScope.get(scope);
            if (value != null && !value.isNull()) {
                return new ResolvedConfig(definition.key(), value, scope, chain.idFor(scope));
            }
        }
        return new ResolvedConfig(definition.key(), definition.defaultValue(), null, null);
    }
}
