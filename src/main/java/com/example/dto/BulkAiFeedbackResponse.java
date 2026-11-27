package com.example.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class BulkAiFeedbackResponse {
    private volatile String status; // PROCESSING, COMPLETED; written by the worker and polled by HTTP threads
    private volatile int totalCount;
    private volatile int processedCount;
    private volatile int successCount;
    private volatile int failCount;
    private volatile int skippedCount;
    private volatile List<String> skippedStudents;
}
