package com.example.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record StudentReconsentRequest(
        @NotBlank @Size(max = 20) String consentVersion,
        @AssertTrue boolean minimumAgeConfirmed,
        @AssertTrue boolean privacyConsent
) {}
