package com.example.dto;

import java.util.Objects;

public record PrintNotebookCleanupDto(Status status, Long pendingFiles) {
    public enum Status { COMPLETED, PENDING, UNKNOWN }

    public PrintNotebookCleanupDto {
        Objects.requireNonNull(status);
        if ((status == Status.COMPLETED && !Long.valueOf(0).equals(pendingFiles))
                || (status == Status.PENDING && (pendingFiles == null || pendingFiles <= 0))
                || (status == Status.UNKNOWN && pendingFiles != null)) {
            throw new IllegalArgumentException("파일 정리 상태와 대기 수량이 일치하지 않습니다");
        }
    }

    public static PrintNotebookCleanupDto completed() {
        return new PrintNotebookCleanupDto(Status.COMPLETED, 0L);
    }

    public static PrintNotebookCleanupDto pending(long files) {
        return files == 0 ? completed() : new PrintNotebookCleanupDto(Status.PENDING, files);
    }

    public static PrintNotebookCleanupDto unknown() {
        return new PrintNotebookCleanupDto(Status.UNKNOWN, null);
    }
}
