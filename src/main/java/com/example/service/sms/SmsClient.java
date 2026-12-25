package com.example.service.sms;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

public interface SmsClient {
    String verifyAccount(SmsCredentials credentials);
    Balance remain(SmsCredentials credentials);
    SendResult sendMass(SmsCredentials credentials, List<OutgoingMessage> messages, String messageType);
    List<Delivery> deliveries(SmsCredentials credentials, String messageId);

    record Balance(BigDecimal balance, BigDecimal point, BigDecimal smsPrice, BigDecimal lmsPrice) {
        @JsonProperty public long smsRemaining() { return remaining(smsPrice); }
        @JsonProperty public long lmsRemaining() { return remaining(lmsPrice); }

        private long remaining(BigDecimal price) {
            return balance.add(point).max(BigDecimal.ZERO).divideToIntegralValue(price).longValueExact();
        }
    }

    record OutgoingMessage(String phone, String text) {
        @Override public String toString() { return "OutgoingMessage[content=REDACTED]"; }
    }
    record SendResult(String messageId, int successCount, Set<String> rejectedPhones) {
        public int errorCount() { return rejectedPhones.size(); }
    }
    record Delivery(String phone, String state) {}
}
