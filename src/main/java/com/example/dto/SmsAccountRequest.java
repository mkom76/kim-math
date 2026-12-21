package com.example.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SmsAccountRequest(
        @NotBlank @Size(max = 100) String userId,
        @NotBlank @Size(max = 512) String apiKey,
        @NotBlank @Size(max = 30) String sender) {
    @Override
    public String toString() {
        return "SmsAccountRequest[credentials=REDACTED]";
    }
}
