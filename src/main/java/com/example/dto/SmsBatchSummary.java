package com.example.dto;

import java.time.LocalDateTime;

public record SmsBatchSummary(Long id, LocalDateTime createdAt, String status, boolean testMode,
                              String messageType, long recipientCount, String purpose,
                              Long assistantClassId, String actorName, String ownerName, String className) {}
