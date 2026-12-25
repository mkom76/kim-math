package com.example.dto;

public record SmsAccountStatus(
        boolean available,
        boolean connected,
        String userId,
        String sender,
        String message) {}
