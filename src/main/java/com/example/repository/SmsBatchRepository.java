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
                b.purpose)
            from SmsBatch b left join b.recipients r on r.skipReason is null
            where b.teacherId = :teacherId and b.academyId = :academyId
            group by b.id, b.createdAt, b.status, b.sentAt, b.testMode, b.messageType, b.purpose
            order by b.id desc
            """)
    List<SmsBatchSummary> history(Long teacherId, Long academyId, LocalDateTime stale, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from SmsBatch b where b.id = :id")
    Optional<SmsBatch> findLockedById(Long id);
}
