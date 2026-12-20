package com.example.controller;

import com.example.dto.StudentDto;
import com.example.dto.StudentPrivacyPurgePreviewDto;
import com.example.dto.StudentPrivacyPurgeRequest;
import com.example.dto.StudentPrivacyPurgeResultDto;
import com.example.dto.PrintNotebookCleanupDto;
import com.example.dto.PrintNotebookFileDeletionDto;
import com.example.dto.PrintNotebookFileDeletionRetryRequest;
import com.example.service.StudentPrivacyPurgeService;
import com.example.service.printnotebook.PrintNotebookFileDeletionService;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

@RestController
@RequestMapping("/api/admin/student-privacy")
@RequiredArgsConstructor
@Slf4j
@PreAuthorize("hasRole('ACADEMY_ADMIN')")
public class AdminStudentPrivacyController {
    private final StudentPrivacyPurgeService privacyService;
    private final PrintNotebookFileDeletionService fileDeletions;

    @GetMapping("/print-notebook-files")
    public List<PrintNotebookFileDeletionDto> pendingFiles(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return fileDeletions.pending();
    }

    @PostMapping("/print-notebook-files/{id}/retry")
    public PrintNotebookCleanupDto retryFiles(@PathVariable Long id,
            @Valid @RequestBody PrintNotebookFileDeletionRetryRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return fileDeletions.retry(id, request);
    }

    @GetMapping("/expired")
    public List<StudentDto> expired() {
        return privacyService.getExpiredStudents();
    }

    @PostMapping("/{studentId}/preview")
    public StudentPrivacyPurgePreviewDto preview(
            @PathVariable Long studentId,
            @Valid @RequestBody StudentPrivacyPurgeRequest request) {
        return privacyService.preview(studentId, request);
    }

    @PostMapping("/{studentId}/purge")
    public StudentPrivacyPurgeResultDto purge(
            @PathVariable Long studentId,
            @Valid @RequestBody StudentPrivacyPurgeRequest request) {
        var result = privacyService.purge(studentId, request);
        // The service proxy has committed here. Never unlink on an uncommitted outer transaction.
        if (result.printNotebookDeletionBatchId() == null
                || TransactionSynchronizationManager.isActualTransactionActive()) return result;
        try {
            return result.withPrintNotebookCleanup(fileDeletions.cleanupBatch(result.printNotebookDeletionBatchId()));
        } catch (RuntimeException error) {
            log.warn("학생 DB 파기 후 HWPX 정리 결과 확인 실패 ({})", error.getClass().getSimpleName());
            return result.withPrintNotebookCleanup(PrintNotebookCleanupDto.unknown());
        }
    }
}
