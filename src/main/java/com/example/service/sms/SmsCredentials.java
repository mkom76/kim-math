package com.example.service.sms;

public record SmsCredentials(
        Long accountId, Long teacherId, String revision,
        String userId, String apiKey, String apiSecret, String sender) {
    static String normalizeSender(String value) {
        if (value == null) return "";
        String number = value.replaceAll("[()\\s-]", "");
        if (number.startsWith("+82")) {
            String local = number.substring(3);
            return local.startsWith("0") ? local : "0" + local;
        }
        return number;
    }

    @Override
    public String toString() {
        return "SmsCredentials[accountId=" + accountId + ", teacherId=" + teacherId
                + ", credentials=REDACTED]";
    }
}
