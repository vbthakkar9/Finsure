package com.finsure.configuration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

/**
 * @param value           the new value
 * @param expectedVersion optional conflict check: the version of the override at this level as last
 *                        read, or -1 when no override existed. Null skips the check.
 */
public record SetConfigValueRequest(@NotNull JsonNode value, Long expectedVersion) {
}
