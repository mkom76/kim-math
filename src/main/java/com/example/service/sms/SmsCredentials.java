package com.example.service.sms;

public record SmsCredentials(
        Long accountId, Long teacherId, String revision,
        String userId, String apiKey, String sender) {
    @Override
    public String toString() {
        return "SmsCredentials[accountId=" + accountId + ", teacherId=" + teacherId
                + ", credentials=REDACTED]";
    }
}
