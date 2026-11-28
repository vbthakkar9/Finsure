package com.finsure.configuration;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * An effective configuration value and where it came from.
 *
 * @param source  the scope that supplied the value, or null when the definition default applies
 */
public record ResolvedConfig(String key, JsonNode value, ConfigScope source, UUID sourceId) {
}
