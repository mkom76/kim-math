package com.example.dto;

import jakarta.validation.constraints.NotNull;

public record PrintNotebookFileDeletionRetryRequest(@NotNull Long confirmationJobId) {
}
