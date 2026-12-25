package com.example.repository;

import com.example.entity.ClassAssistant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ClassAssistantRepository extends JpaRepository<ClassAssistant, ClassAssistant.PK> {
    interface SmsAssignment {
        Long getOwnerId();
        String getOwnerName();
        String getClassName();
    }

    // Lock the live class, assignment and memberships together with the dispatch decision.
    @Query(value = """
            SELECT c.owner_teacher_id AS ownerId, t.name AS ownerName, c.name AS className
            FROM class_assistants ca
            JOIN academy_classes c ON c.id = ca.class_id
            JOIN teacher_academies a ON a.teacher_id = ca.teacher_id AND a.academy_id = c.academy_id
            JOIN teacher_academies o ON o.teacher_id = c.owner_teacher_id AND o.academy_id = c.academy_id
            JOIN teachers t ON t.id = c.owner_teacher_id
            WHERE ca.class_id = :classId AND ca.teacher_id = :assistantId AND c.academy_id = :academyId
              AND c.ended_at IS NULL AND a.role = 'ASSISTANT' AND o.role IN ('TEACHER', 'ACADEMY_ADMIN')
            FOR UPDATE
            """, nativeQuery = true)
    Optional<SmsAssignment> lockSmsAssignment(Long classId, Long assistantId, Long academyId);

    List<ClassAssistant> findByClassId(Long classId);
    List<ClassAssistant> findByTeacherId(Long teacherId);
    List<ClassAssistant> findByClassIdIn(List<Long> classIds);
    boolean existsByClassIdAndTeacherId(Long classId, Long teacherId);
    long deleteByClassIdAndTeacherId(Long classId, Long teacherId);
    long deleteByTeacherId(Long teacherId);

    /**
     * Remove this teacher's assistant assignments scoped to the given academy
     * only. Used when a teacher is removed from one academy but remains a
     * member of others.
     */
    @Modifying
    @Query("DELETE FROM ClassAssistant ca WHERE ca.teacherId = :teacherId AND ca.classId IN " +
           "(SELECT c.id FROM AcademyClass c WHERE c.academy.id = :academyId)")
    int deleteByTeacherIdInAcademy(@Param("teacherId") Long teacherId,
                                   @Param("academyId") Long academyId);
}
