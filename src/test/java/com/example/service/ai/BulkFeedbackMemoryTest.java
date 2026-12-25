package com.example.service.ai;

import com.example.config.security.TenantContext;
import com.example.dto.BulkAiFeedbackRequest;
import com.example.dto.BulkAiFeedbackResponse;
import com.example.entity.Lesson;
import com.example.entity.TeacherAcademyRole;
import com.example.repository.LessonRepository;
import com.example.repository.StudentLessonRepository;
import com.example.service.AuthorizationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BulkFeedbackMemoryTest {
    private final LessonRepository lessons = mock(LessonRepository.class);
    private final StudentLessonRepository students = mock(StudentLessonRepository.class);
    private final BulkAiFeedbackProcessor processor = mock(BulkAiFeedbackProcessor.class);
    private final AiFeedbackService service = new AiFeedbackService(null, null, students, null, lessons, null,
            processor, mock(AuthorizationService.class), null, null);
    private final Instant start = Instant.parse("2026-11-27T00:00:00Z");

    @BeforeEach void prepare() {
        tenant(2L);
        now(start);
        when(lessons.findById(anyLong())).thenAnswer(call -> Optional.of(Lesson.builder().id(call.getArgument(0)).build()));
        when(students.findByLessonId(anyLong())).thenReturn(List.of());
    }
    @AfterEach void clear() { TenantContext.clear(); }
    private void tenant(long academy) { TenantContext.set(1L, academy, TeacherAcademyRole.TEACHER); }
    private void now(Instant time) { ReflectionTestUtils.setField(service, "bulkStatusClock", Clock.fixed(time, ZoneOffset.UTC)); }
    private BulkAiFeedbackResponse start(long lesson) {
        var request = new BulkAiFeedbackRequest(); request.setLessonId(lesson); request.setTeacherId(99L);
        return service.startBulkFeedback(request);
    }
    private void finish(long lesson, BulkAiFeedbackResponse response) {
        response.setStatus("COMPLETED");
        service.finishBulkFeedback(lesson, response, TenantContext.current());
    }

    @Test void ttl_starts_at_completion_and_does_not_expire_running_jobs() {
        var status = start(1);
        verify(processor).processAsync(argThat(request -> request.getTeacherId().equals(1L)), anyList(), same(status), any());
        now(start.plusSeconds(6 * 3600));
        assertThat(service.getBulkStatus(1L)).isSameAs(status);
        finish(1, status);
        now(start.plusSeconds(6 * 3600 + 1799));
        assertThat(service.getBulkStatus(1L)).isSameAs(status);
        now(start.plusSeconds(6 * 3600 + 1800));
        assertThat(service.getBulkStatus(1L)).isNull();
    }

    @Test void a_full_cache_evicts_completed_statuses_and_preserves_running_jobs() {
        var running = start(1);
        for (long lesson = 2; lesson <= 64; lesson++) finish(lesson, start(lesson));
        start(65);
        assertThat(service.getBulkStatus(1L)).isSameAs(running);
        assertThat(service.getBulkStatus(2L)).isNull();
        assertThat(service.getBulkStatus(64L)).isNotNull();
        assertThat(service.getBulkStatus(65L)).isNotNull();
    }

    @Test void all_running_statuses_are_bounded_and_duplicate_starts_are_reused() {
        var first = start(1);
        for (long lesson = 2; lesson <= 64; lesson++) start(lesson);
        assertThat(start(1)).isSameAs(first);
        assertThatThrownBy(() -> start(65)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(429));
        verify(processor, times(64)).processAsync(any(), anyList(), any(), any());
    }

    @Test void eviction_keeps_a_long_running_job_that_has_only_just_completed() {
        var longRunning = start(1);
        for (long lesson = 2; lesson <= 64; lesson++) finish(lesson, start(lesson));
        now(start.plusSeconds(60)); finish(1, longRunning); start(65);
        assertThat(service.getBulkStatus(1L)).isSameAs(longRunning);
        assertThat(service.getBulkStatus(2L)).isNull();
    }

    @Test void rejection_returns_429_without_leaving_a_stuck_status_and_allows_retry() {
        doThrow(new TaskRejectedException("full")).when(processor).processAsync(any(), anyList(), any(), any());
        assertThatThrownBy(() -> start(1)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(429));
        assertThat(service.getBulkStatus(1L)).isNull();
        reset(processor);
        assertThat(start(1).getStatus()).isEqualTo("PROCESSING");
    }

    @Test void academy_namespaces_and_late_completion_cannot_replace_another_job() {
        var first = start(1); finish(1, first);
        var replacement = start(1);
        finish(1, first);
        tenant(3L);
        assertThat(service.getBulkStatus(1L)).isNull();
        var otherAcademy = start(1);
        tenant(2L);
        now(start.plusSeconds(3600));
        assertThat(service.getBulkStatus(1L)).isSameAs(replacement);
        tenant(3L);
        assertThat(service.getBulkStatus(1L)).isSameAs(otherAcademy);
    }

    @Test void simultaneous_starts_for_one_lesson_submit_only_one_worker() throws Exception {
        try (var threads = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2); var go = new CountDownLatch(1);
            java.util.concurrent.Callable<BulkAiFeedbackResponse> call = () -> {
                tenant(2L); ready.countDown();
                try { if (!go.await(3, TimeUnit.SECONDS)) throw new AssertionError("start gate"); return start(1); }
                finally { TenantContext.clear(); }
            };
            var first = threads.submit(call); var second = threads.submit(call);
            assertThat(ready.await(3, TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(first.get(3, TimeUnit.SECONDS)).isSameAs(second.get(3, TimeUnit.SECONDS));
            verify(processor).processAsync(any(), anyList(), any(), any());
        }
    }
}
