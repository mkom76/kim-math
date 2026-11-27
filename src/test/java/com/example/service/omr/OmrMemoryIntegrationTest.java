package com.example.service.omr;

import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.QuestionType;
import com.example.entity.TestQuestion;
import com.example.entity.Lesson;
import com.example.entity.TeacherAcademyRole;
import com.example.config.security.TenantContext;
import com.example.dto.BulkAiFeedbackRequest;
import com.example.service.AuthorizationService;
import com.example.service.ai.AiFeedbackService;
import com.example.service.notebook.NotebookPhotoCodec;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest
@ActiveProfiles({"prod", "test"})
@Transactional
class OmrMemoryIntegrationTest {
    @Autowired OmrService service;
    @Autowired EntityManager em;
    @Autowired HikariDataSource dataSource;
    @Autowired AiFeedbackService aiFeedback;
    @MockitoBean AuthorizationService authorization;

    @Test void production_context_and_database_can_process_scans_with_the_smaller_heap() throws Exception {
        var academy = Academy.builder().name("메모리 검증 학원").build();
        em.persist(academy);
        var classroom = AcademyClass.builder().name("검증 반").academy(academy).build();
        em.persist(classroom);
        var test = com.example.entity.Test.builder().title("OMR 검증").academy(academy).academyClass(classroom).build();
        em.persist(test);
        em.persist(TestQuestion.builder().test(test).number(1).points(100.0).questionType(QuestionType.OBJECTIVE).build());
        em.flush();

        for (int i = 0; i < 3; i++) {
            var scan = service.scan(test.getId(), OmrServiceTest.scannedPdf());
            assertThat(scan.pages()).hasSize(3).allSatisfy(page -> {
                assertThat(page.recognized()).isTrue();
                assertThat(page.marks().getFirst().answer()).isEqualTo("1");
            });
        }
        // Exercise the existing maximum-resolution photo path alongside OMR on the same small heap.
        byte[] photo = largePhoto();
        try (var workers = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2); var go = new CountDownLatch(1);
            Callable<byte[]> normalize = () -> {
                ready.countDown();
                if (!go.await(5, TimeUnit.SECONDS)) throw new AssertionError("photo start gate");
                return NotebookPhotoCodec.photo(photo, 0);
            };
            var first = workers.submit(normalize); var second = workers.submit(normalize);
            assertThat(ready.await(3, TimeUnit.SECONDS)).isTrue(); go.countDown();
            assertThat(service.scan(test.getId(), OmrServiceTest.scannedPdf()).pages()).hasSize(3);
            assertThat(first.get(15, TimeUnit.SECONDS)).isNotEmpty();
            assertThat(second.get(15, TimeUnit.SECONDS)).isNotEmpty();
        }
        assertThat(dataSource.getMinimumIdle()).isEqualTo(2);
        assertThat(dataSource.getMaximumPoolSize()).isEqualTo(10);
    }

    @Test void actual_async_worker_records_completion_and_allows_another_job() {
        var academy = Academy.builder().name("비동기 검증 학원").build(); em.persist(academy);
        var classroom = AcademyClass.builder().name("검증 반").academy(academy).ownerTeacherId(1L).build(); em.persist(classroom);
        var lesson = Lesson.builder().academy(academy).academyClass(classroom).lessonDate(LocalDate.of(2026, 11, 27)).build();
        em.persist(lesson); em.flush();
        TenantContext.set(1L, academy.getId(), TeacherAcademyRole.TEACHER);
        try {
            var request = new BulkAiFeedbackRequest(); request.setLessonId(lesson.getId());
            // No students: exercise the real @Async/lazy-proxy completion path without external API calls.
            var first = aiFeedback.startBulkFeedback(request);
            await().pollInSameThread().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(aiFeedback.getBulkStatus(lesson.getId()).getStatus()).isEqualTo("COMPLETED"));
            await().pollInSameThread().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(aiFeedback.startBulkFeedback(request)).isNotSameAs(first));
        } finally { TenantContext.clear(); }
    }

    private byte[] largePhoto() throws Exception {
        var image = new BufferedImage(4000, 4000, BufferedImage.TYPE_INT_RGB);
        try (var output = new ByteArrayOutputStream()) {
            ImageIO.write(image, "jpeg", output);
            return output.toByteArray();
        } finally { image.flush(); }
    }
}
