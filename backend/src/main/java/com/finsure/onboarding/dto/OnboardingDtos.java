package com.finsure.onboarding.dto;

import com.finsure.company.dto.CompanyDtos.CreateCompanyRequest;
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

    /**
     * One store to create. Either {@code companyId} (existing company) or {@code newCompany}.
     * If both are omitted and the organization has exactly one company, that company is used.
     * Items naming the same new company (by name) share one company.
     */
    public record StoreItem(UUID companyId, @Valid CreateCompanyRequest newCompany, @NotNull @Valid StoreDetails store) {
    }

    public record AddStoresRequest(@NotEmpty @Size(max = 25) List<@Valid @NotNull StoreItem> stores) {
    }

    public record AddStoresResponse(List<StoreDto> stores, int companiesCreated) {
    }

    public record Step(String key, String label, boolean done) {
    }

    public record OnboardingStatus(UUID organizationId, long companies, long gstRegistrations, long stores,
                                   List<Step> steps, boolean complete) {
    }
}
