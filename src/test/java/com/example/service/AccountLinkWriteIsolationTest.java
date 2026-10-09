package com.example.service;

import com.example.entity.Account;
import com.example.entity.Academy;
import com.example.entity.AcademyClass;
import com.example.entity.Student;
import com.example.entity.Teacher;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class AccountLinkWriteIsolationTest {
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;
    @PersistenceContext private EntityManager em;
    private TransactionTemplate transaction;
    private Fixture fixture;

    @BeforeEach
    void setUp() {
        transaction = new TransactionTemplate(transactionManager);
        fixture = transaction.execute(status -> {
            Account account = Account.builder().build();
            em.persist(account);
            Academy academy = Academy.builder().name("동시 계정 연결 테스트").build();
            em.persist(academy);
            AcademyClass academyClass = AcademyClass.builder().name("테스트 반").academy(academy).build();
            em.persist(academyClass);
            Student student = Student.builder().name("학생").school("테스트고").grade("고1")
                    .academy(academy).academyClass(academyClass).build();
            em.persist(student);
            Teacher teacher = Teacher.builder().name("교사").username("write-isolation-" + UUID.randomUUID()).build();
            em.persist(teacher);
            em.flush();
            return new Fixture(student.getId(), teacher.getId(), account.getId(), academyClass.getId(), academy.getId());
        });
    }

    @AfterEach
    void tearDown() {
        if (fixture == null) return;
        transaction.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM students WHERE id = ?", fixture.studentId());
            jdbc.update("DELETE FROM teachers WHERE id = ?", fixture.teacherId());
            jdbc.update("DELETE FROM academy_classes WHERE id = ?", fixture.classId());
            jdbc.update("DELETE FROM academies WHERE id = ?", fixture.academyId());
            jdbc.update("DELETE FROM accounts WHERE id = ?", fixture.accountId());
        });
    }

    @Test
    void student_pin_login_loaded_before_merge_cannot_erase_committed_kakao_connection() throws Exception {
        assertConcurrentLinkIsPreserved(Student.class, fixture.studentId(), "students");
    }

    @Test
    void teacher_pin_login_loaded_before_link_cannot_erase_committed_kakao_connection() throws Exception {
        assertConcurrentLinkIsPreserved(Teacher.class, fixture.teacherId(), "teachers");
    }

    private void assertConcurrentLinkIsPreserved(Class<?> type, Long id, String table) throws Exception {
        CountDownLatch staleEntityLoaded = new CountDownLatch(1);
        CountDownLatch linkCommitted = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pinLogin = executor.submit(() -> transaction.executeWithoutResult(status -> {
                Object profile = em.find(type, id);
                staleEntityLoaded.countDown();
                await(linkCommitted);
                // Mirrors PIN login's managed-entity credential/timestamp writes.
                if (profile instanceof Student student) {
                    student.setPinHash("new-student-pin-hash");
                    student.setLastLoginAt(LocalDateTime.now());
                } else if (profile instanceof Teacher teacher) {
                    teacher.setPinHash("new-teacher-pin-hash");
                    teacher.setLastLoginAt(LocalDateTime.now());
                }
                em.flush();
            }));
            try {
                assertThat(staleEntityLoaded.await(5, TimeUnit.SECONDS)).isTrue();
                transaction.executeWithoutResult(status ->
                        jdbc.update("UPDATE " + table + " SET account_id = ? WHERE id = ?", fixture.accountId(), id));
            } finally {
                linkCommitted.countDown();
            }
            pinLogin.get(5, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT account_id FROM " + table + " WHERE id = ?", Long.class, id))
                .isEqualTo(fixture.accountId());
        assertThat(jdbc.queryForObject("SELECT pin_hash FROM " + table + " WHERE id = ?", String.class, id))
                .startsWith("new-");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test timed out");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private record Fixture(Long studentId, Long teacherId, Long accountId, Long classId, Long academyId) {}
}
