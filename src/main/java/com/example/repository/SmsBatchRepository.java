package com.example.repository;

import com.example.entity.SmsBatch;
import com.example.dto.SmsBatchSummary;
import org.springframework.data.domain.Pageable;
import java.time.LocalDateTime;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface SmsBatchRepository extends JpaRepository<SmsBatch, Long> {
    Optional<SmsBatch> findByTeacherIdAndRequestId(Long teacherId, String requestId);

    @Query("""
            select new com.example.dto.SmsBatchSummary(b.id, b.createdAt,
                case when b.status = 'SENDING' and b.sentAt < :stale then 'UNKNOWN' else b.status end,
                b.testMode, b.messageType, count(r.id),
                b.purpose, b.assistantClassId, actor.name, owner.name, c.name)
            from SmsBatch b left join b.recipients r on r.skipReason is null
            join TeacherSmsAccount account on account.id = b.accountId
            join Teacher actor on actor.id = b.teacherId
            join Teacher owner on owner.id = account.teacherId
            left join AcademyClass c on c.id = b.assistantClassId and c.academy.id = b.academyId
            where b.academyId = :academyId and (
                (account.teacherId = :teacherId and (:assistant = false or (b.teacherId = :teacherId and b.assistantClassId is null)))
                or (:assistant = true and b.teacherId = :teacherId and c.endedAt is null
                    and c.ownerTeacherId = account.teacherId
                    and exists (select 1 from ClassAssistant ca where ca.classId = c.id and ca.teacherId = :teacherId)
                    and exists (select 1 from TeacherAcademy ta where ta.academyId = b.academyId
                        and ta.teacherId = account.teacherId and ta.role in ('TEACHER', 'ACADEMY_ADMIN'))))
            group by b.id, b.createdAt, b.status, b.sentAt, b.testMode, b.messageType, b.purpose,
                     b.assistantClassId, actor.name, owner.name, c.name
            order by b.id desc
            """)
    List<SmsBatchSummary> history(Long teacherId, Long academyId, boolean assistant, LocalDateTime stale, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from SmsBatch b where b.id = :id")
    Optional<SmsBatch> findLockedById(Long id);
}
