package com.example.dto;

import com.example.entity.SmsBatch;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record SmsBatchDto(
        Long id, String purpose, String status, String messageType, String sender,
        boolean testMode, LocalDateTime createdAt, String providerMessageId, String note,
        List<Recipient> recipients, List<Skipped> skipped, Long assistantClassId, Billing billing) {
    public record Billing(String ownerName, String className, BigDecimal estimatedCost) {}

    public SmsBatchDto withBilling(Billing details) {
        return new SmsBatchDto(id, purpose, status, messageType, sender, testMode, createdAt, providerMessageId,
                note, recipients, skipped, assistantClassId, details);
    }

    public record Recipient(Long studentId, String studentName, String phone,
                            String text, String deliveryState) {}
    public record Skipped(Long studentId, String studentName, String reason) {}

    private static String mask(String phone) {
        if (phone == null || phone.length() < 7) return "";
        return phone.substring(0, 3) + "-****-" + phone.substring(phone.length() - 4);
    }

    public static SmsBatchDto from(SmsBatch batch) {
        String sender = batch.getAssistantClassId() == null ? batch.getSender() : "****-" +
                batch.getSender().substring(batch.getSender().length() - 4);
        return new SmsBatchDto(batch.getId(), batch.getPurpose(), batch.getStatus(),
                batch.getMessageType(), sender, batch.isTestMode(), batch.getCreatedAt(),
                batch.getProviderMessageId(), batch.getNote(),
                batch.getRecipients().stream().filter(r -> r.getSkipReason() == null)
                        .map(r -> new Recipient("DIRECT".equals(batch.getPurpose()) ? null : r.getStudentId(),
                                r.getStudentName(), mask(r.getPhone()),
                                r.getText(), r.getDeliveryState())).toList(),
                batch.getRecipients().stream().filter(r -> r.getSkipReason() != null)
                        .map(r -> new Skipped(r.getStudentId(), r.getStudentName(), r.getSkipReason())).toList(),
                batch.getAssistantClassId(), null);
    }
}
