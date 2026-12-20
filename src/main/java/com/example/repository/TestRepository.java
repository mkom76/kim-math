package com.example.repository;

import com.example.entity.Test;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import java.util.Optional;
import jakarta.persistence.LockModeType;

@Repository
public interface TestRepository extends JpaRepository<Test, Long> {
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT t FROM Test t WHERE t.id = :id")
    Optional<Test> findByIdForQuestionRead(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Test t WHERE t.id = :id")
    Optional<Test> findByIdForQuestionWrite(@Param("id") Long id);

    @Query("""
            select t from Test t left join ExamPdfImport p on p.testId = t.id
            where (:archived = true and p.archivedAt is not null)
               or (:archived = false and p.archivedAt is null)
            """)
    Page<Test> findForManagement(@Param("archived") boolean archived, Pageable pageable);

    @Query("select count(p) > 0 from ExamPdfImport p where p.testId = :id and p.archivedAt is not null")
    boolean isArchived(@Param("id") Long id);

    // Only pass authorized test IDs. Jobs reference test IDs without a foreign key.
    @Query(value = """
            select t.id from tests t where t.id in (:ids) and t.lesson_id is null
            and not exists (select 1 from student_submissions s where s.test_id = t.id)
            and not exists (select 1 from test_questions q join student_submission_details d
                            on d.question_id = q.id where q.test_id = t.id)
            and not exists (select 1 from print_notebook_jobs j where j.test_id = t.id)
            """, nativeQuery = true)
    List<Long> findUnusedIds(@Param("ids") Collection<Long> ids);

    // Avoid ORM cascades to submissions. The caller holds the test lock until commit.
    @Modifying
    @Query(value = "delete from tests where id = :id and lesson_id is null", nativeQuery = true)
    int deleteUnlinked(@Param("id") Long id);

    @Query("SELECT t FROM Test t WHERE t.academy.id = :academyId " +
           "AND t.academyClass.id = :classId AND t.lesson IS NULL " +
           "AND NOT EXISTS (SELECT 1 FROM ExamPdfImport p WHERE p.testId = t.id AND p.archivedAt IS NOT NULL)")
    List<Test> findUnattachedByAcademyIdAndClassId(
            @Param("academyId") Long academyId,
            @Param("classId") Long classId);

    List<Test> findAllByOrderByCreatedAtDesc();
}
