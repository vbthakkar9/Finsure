package com.finsure.onboarding;

import com.finsure.common.api.ApiResponse;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresRequest;
import com.finsure.onboarding.dto.OnboardingDtos.AddStoresResponse;
import com.finsure.onboarding.dto.OnboardingDtos.OnboardingStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Onboarding")
@RestController
@RequestMapping("/api/v1/onboarding")
@RequiredArgsConstructor
public class OnboardingController {

    private final OnboardingService onboardingService;

    @Operation(summary = "Setup checklist for the selected organization")
    @GetMapping("/status")
    public ApiResponse<OnboardingStatus> status() {
        return ApiResponse.ok(onboardingService.status());
    }

    @Operation(summary = "Add several stores at once, optionally creating companies (one transaction)")
    @PostMapping("/stores")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AddStoresResponse> addStores(@Valid @RequestBody AddStoresRequest request) {
        return ApiResponse.ok(onboardingService.addStores(request));
    }
}
