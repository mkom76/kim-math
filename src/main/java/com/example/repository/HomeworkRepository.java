package com.example.repository;

import com.example.entity.Homework;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import java.util.Collection;
import java.util.Optional;
import java.util.List;

@Repository
public interface HomeworkRepository extends JpaRepository<Homework, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Homework> findLockedById(Long id);

    @Query("""
            select h from Homework h left join HomeworkPdfImport p on p.homeworkId = h.id
            where (:archived = true and p.archivedAt is not null)
               or (:archived = false and p.archivedAt is null)
            """)
    Page<Homework> findForManagement(@Param("archived") boolean archived, Pageable pageable);

    @Query("""
            select h from Homework h where h.academy.id = :academyId and not exists
            (select 1 from HomeworkPdfImport p where p.homeworkId = h.id and p.archivedAt is not null)
            """)
    List<Homework> findAvailableByAcademyId(@Param("academyId") Long academyId);

    // Include records outside the current teacher's class filter, returning only already authorized IDs.
    @Query(value = """
            select h.id from homeworks h where h.id in (:ids) and h.lesson_id is null
            and not exists (select 1 from lesson_homeworks l where l.homework_id = h.id)
            and not exists (select 1 from student_homeworks s where s.homework_id = h.id)
            and not exists (select 1 from student_lessons a where a.assigned_homework_id = h.id)
            and not exists (select 1 from clinic_homework_progress c where c.homework_id = h.id)
            """, nativeQuery = true)
    List<Long> findUnreferencedIds(@Param("ids") Collection<Long> ids);

    // Avoid cascading through Homework.studentHomeworks. FK failures must roll back the transaction.
    @Modifying
    @Query(value = "delete from homeworks where id = :id and lesson_id is null", nativeQuery = true)
    int deleteUnlinked(@Param("id") Long id);

    @Query("select count(p) > 0 from HomeworkPdfImport p where p.homeworkId = :id and p.archivedAt is not null")
    boolean isArchived(@Param("id") Long id);

    @Query("SELECT h FROM Homework h WHERE h.academy.id = :academyId " +
           "AND h.academyClass.id = :classId AND h.lesson IS NULL")
    List<Homework> findUnattachedByAcademyIdAndClassId(
            @Param("academyId") Long academyId,
            @Param("classId") Long classId);

    List<Homework> findAllByOrderByCreatedAtDesc();
}
