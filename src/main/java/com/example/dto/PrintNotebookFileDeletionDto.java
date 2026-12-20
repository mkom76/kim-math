package com.example.dto;

import java.time.LocalDateTime;

public record PrintNotebookFileDeletionDto(Long id, LocalDateTime createdAt, int attempts, String lastFailure) {
}
