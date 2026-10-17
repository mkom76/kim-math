package com.example.dto;

import jakarta.validation.constraints.NotNull;

public record StudentPrivacyConfirmationRequest(@NotNull Long confirmationStudentId) {}
