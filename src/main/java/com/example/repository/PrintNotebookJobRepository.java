package com.example.repository;
import com.example.entity.PrintNotebookJob;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import java.util.*;
public interface PrintNotebookJobRepository extends JpaRepository<PrintNotebookJob,String> {
    List<PrintNotebookJob> findTop50ByTestIdOrderByCreatedAtDesc(Long testId);
    Optional<PrintNotebookJob> findByTestIdAndRequestKey(Long testId,String requestKey);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select j from PrintNotebookJob j where j.id=:id")
    Optional<PrintNotebookJob> locked(String id);
    @Query("select j.id from PrintNotebookJob j where j.academyId=:academy and j.classId=:classId and j.status in ('QUEUED','RUNNING') order by j.createdAt")
    List<String> candidates(Long academy,Long classId,org.springframework.data.domain.Pageable page);
    @Query("select j.id from PrintNotebookJob j where j.expiresAt<:now and j.status<>'EXPIRED' order by j.expiresAt,j.id")
    List<String> findExpiredIds(java.time.Instant now,org.springframework.data.domain.Pageable page);
}
