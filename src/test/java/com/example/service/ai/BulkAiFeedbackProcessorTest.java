package com.example.service.ai;

import com.example.config.security.TenantContext;
import com.example.dto.BulkAiFeedbackRequest;
import com.example.dto.BulkAiFeedbackResponse;
import com.example.entity.AttendanceStatus;
import com.example.entity.TeacherAcademyRole;
import com.example.service.DailyFeedbackService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BulkAiFeedbackProcessorTest {
    private final AiFeedbackService service = mock(AiFeedbackService.class);
    private final DailyFeedbackService daily = mock(DailyFeedbackService.class);
    private final BulkAiFeedbackProcessor processor = new BulkAiFeedbackProcessor(service, daily);
    private final TenantContext.Context context = new TenantContext.Context(1L, 2L, TeacherAcademyRole.TEACHER, null, false);
    private final BulkAiFeedbackRequest request = new BulkAiFeedbackRequest();
    @AfterEach void clear() { TenantContext.clear(); }
    private BulkAiFeedbackResponse status(int total) {
        request.setLessonId(3L);
        return BulkAiFeedbackResponse.builder().status("PROCESSING").totalCount(total).skippedStudents(List.of()).build();
    }

    @Test void completed_jobs_record_completion_and_clear_tenant_context() {
        var status = status(2);
        processor.processAsync(request, List.of(
                new BulkAiFeedbackProcessor.StudentSnapshot(1L, "학생A", AttendanceStatus.ABSENT, null),
                new BulkAiFeedbackProcessor.StudentSnapshot(2L, "학생B", AttendanceStatus.VIDEO, null)), status, context);
        assertThat(status.getStatus()).isEqualTo("COMPLETED");
        assertThat(status.getProcessedCount()).isEqualTo(2);
        assertThat(status.getSkippedCount()).isEqualTo(2);
        verify(service).finishBulkFeedback(3L, status, context);
        assertThat(TenantContext.current()).isNull();
    }

    @Test void unexpected_worker_failure_completes_the_job_instead_of_retaining_processing_forever() {
        var status = status(1);
        processor.processAsync(request, Arrays.asList((BulkAiFeedbackProcessor.StudentSnapshot) null), status, context);
        assertThat(status.getStatus()).isEqualTo("COMPLETED");
        assertThat(status.getFailCount()).isEqualTo(1);
        assertThat(status.getProcessedCount()).isEqualTo(1);
        verify(service).finishBulkFeedback(3L, status, context);
        assertThat(TenantContext.current()).isNull();
    }

    @Test void tenant_context_is_cleared_even_if_recording_completion_fails() {
        var status = status(0);
        doThrow(new IllegalStateException("completion failed")).when(service).finishBulkFeedback(3L, status, context);
        assertThatThrownBy(() -> processor.processAsync(request, List.of(), status, context)).isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.current()).isNull();
    }
}
