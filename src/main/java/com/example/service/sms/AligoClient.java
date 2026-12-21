package com.example.service.sms;

import java.util.List;

public interface AligoClient {
    Balance remain(SmsCredentials credentials);
    SendResult sendMass(SmsCredentials credentials, List<OutgoingMessage> messages,
                        String messageType, boolean testMode);
    List<Delivery> deliveries(SmsCredentials credentials, String messageId);

    record Balance(int smsRemaining, int lmsRemaining) {}
    record OutgoingMessage(String phone, String text) {
        @Override
        public String toString() { return "OutgoingMessage[content=REDACTED]"; }
    }
    record SendResult(String messageId, int successCount, int errorCount) {}
    record Delivery(String phone, String state) {}
}
