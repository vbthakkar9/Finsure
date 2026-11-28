package com.finsure.configuration.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

public record SetConfigValueRequest(@NotNull JsonNode value) {
}
