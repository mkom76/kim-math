package com.example.dto;

public record SmsAccountRequest(String apiKey, String apiSecret, String sender) {
    @Override
    public String toString() {
        return "SmsAccountRequest[credentials=REDACTED]";
    }
}
