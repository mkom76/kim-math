package com.example.dto;

import jakarta.validation.constraints.NotNull;

public record KakaoUnlinkRetryRequest(@NotNull Long confirmationJobId) {}
