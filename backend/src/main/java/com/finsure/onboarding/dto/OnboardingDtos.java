package com.finsure.onboarding.dto;

import com.finsure.store.dto.StoreDtos.StoreDetails;
import com.finsure.store.dto.StoreDtos.StoreDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public final class OnboardingDtos {

    private OnboardingDtos() {
    }

    /** Several stores created in one transaction. */
    public record AddStoresRequest(@NotEmpty @Size(max = 25) List<@Valid @NotNull StoreDetails> stores) {
    }

    public record AddStoresResponse(List<StoreDto> stores) {
    }

    public record Step(String key, String label, boolean done) {
    }

    public record OnboardingStatus(UUID organizationId, long gstRegistrations, long stores, List<Step> steps,
                                   boolean complete) {
    }
}
