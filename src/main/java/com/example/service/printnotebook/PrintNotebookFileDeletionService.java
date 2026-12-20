package com.example.service.printnotebook;

import com.example.config.security.TenantContext;
import com.example.dto.PrintNotebookCleanupDto;
import com.example.dto.PrintNotebookFileDeletionDto;
import com.example.dto.PrintNotebookFileDeletionRetryRequest;
import com.example.exception.ForbiddenException;
import com.example.service.AuthorizationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

/** The queue survives a committed DB erasure even when storage is temporarily unavailable. */
@Service
@Slf4j
public class PrintNotebookFileDeletionService {
    private final NamedParameterJdbcTemplate jdbc;
    private final PrintFiles files;
    private final AuthorizationService authorization;
    private final TransactionTemplate attempts;

    public PrintNotebookFileDeletionService(NamedParameterJdbcTemplate jdbc, PrintFiles files,
            AuthorizationService authorization, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.files = files;
        this.authorization = authorization;
        this.attempts = new TransactionTemplate(transactions);
        this.attempts.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Long academyId, String batchId, List<String> keys) {
        if (academyId == null || batchId == null) throw new IllegalArgumentException("파일 정리 범위를 확인해주세요");
        for (String key : keys) {
            if (!PrintFiles.validKey(key)) throw new IllegalArgumentException("서버 ZIP 식별자가 올바르지 않습니다");
            jdbc.update("INSERT INTO print_notebook_file_deletions "
                            + "(academy_id,batch_id,artifact_key,created_at,attempts) "
                            + "VALUES (:academyId,:batchId,:key,:createdAt,0)",
                    new MapSqlParameterSource("academyId", academyId).addValue("batchId", batchId)
                            .addValue("key", key).addValue("createdAt", LocalDateTime.now()));
        }
    }

    @Transactional(readOnly = true)
    public List<PrintNotebookFileDeletionDto> pending() {
        return jdbc.query("SELECT id,created_at,attempts,last_failure FROM print_notebook_file_deletions "
                        + "WHERE academy_id=:academyId ORDER BY created_at,id LIMIT 100",
                new MapSqlParameterSource("academyId", requireAdmin()),
                (row, index) -> new PrintNotebookFileDeletionDto(row.getLong("id"),
                        row.getTimestamp("created_at").toLocalDateTime(), row.getInt("attempts"),
                        row.getString("last_failure")));
    }

    /** Called only after the student erasure transaction committed, never from inside that transaction. */
    public PrintNotebookCleanupDto cleanupBatch(String batchId) {
        Long academyId = requireAdmin();
        if (batchId == null) return PrintNotebookCleanupDto.completed();
        var parameters = new MapSqlParameterSource("academyId", academyId).addValue("batchId", batchId);
        try {
            var ids = jdbc.queryForList("SELECT id FROM print_notebook_file_deletions "
                    + "WHERE academy_id=:academyId AND batch_id=:batchId ORDER BY id", parameters, Long.class);
            for (Long id : ids) attempt(id, academyId);
            Long remaining = jdbc.queryForObject("SELECT COUNT(*) FROM print_notebook_file_deletions "
                    + "WHERE academy_id=:academyId AND batch_id=:batchId", parameters, Long.class);
            return PrintNotebookCleanupDto.pending(remaining == null ? 0 : remaining);
        } catch (RuntimeException error) {
            // Do not turn a committed student erasure into an HTTP error suggesting nothing changed.
            log.warn("HWPX 파일 정리 결과 확인 실패 ({})", error.getClass().getSimpleName());
            return PrintNotebookCleanupDto.unknown();
        }
    }

    public PrintNotebookCleanupDto retry(Long id, PrintNotebookFileDeletionRetryRequest request) {
        Long academyId = requireAdmin();
        if (id == null || request == null || !id.equals(request.confirmationJobId())) {
            throw new IllegalArgumentException("다시 정리할 파일 작업 ID를 정확히 입력해주세요");
        }
        return attempt(id, academyId) ? PrintNotebookCleanupDto.completed() : PrintNotebookCleanupDto.pending(1);
    }

    /** No browser entry point. Finish already-authorized work even when notebook creation is disabled. */
    public void retryScheduled() {
        var candidates = jdbc.query("SELECT id,academy_id FROM print_notebook_file_deletions "
                        + "ORDER BY COALESCE(last_attempt_at,created_at),id LIMIT 50",
                new MapSqlParameterSource(), (row, index) -> new Candidate(row.getLong(1), row.getLong(2)));
        for (var candidate : candidates) {
            try {
                attempt(candidate.id(), candidate.academyId());
            } catch (RuntimeException error) {
                log.warn("HWPX 파일 정리 재시도 실패 ({})", error.getClass().getSimpleName());
            }
        }
    }

    private boolean attempt(Long id, Long academyId) {
        return Boolean.TRUE.equals(attempts.execute(status -> {
            var parameters = new MapSqlParameterSource("id", id);
            var rows = jdbc.query("SELECT academy_id,artifact_key FROM print_notebook_file_deletions "
                            + "WHERE id=:id FOR UPDATE", parameters,
                    (row, index) -> new CandidateFile(row.getLong("academy_id"), row.getString("artifact_key")));
            if (rows.isEmpty()) return true; // A concurrent retry already finished it.
            var job = rows.getFirst();
            if (!academyId.equals(job.academyId())) throw new ForbiddenException("다른 학원의 파일 정리 작업입니다");
            String failure = null;
            Long liveReferences = jdbc.queryForObject("SELECT COUNT(*) FROM print_notebook_jobs "
                    + "WHERE artifact_key=:key", new MapSqlParameterSource("key", job.key()), Long.class);
            if (liveReferences != null && liveReferences > 0) {
                failure = "LIVE_REFERENCE";
            } else if (!files.configured()) {
                failure = "STORAGE_NOT_CONFIGURED";
            } else {
                try {
                    files.delete(job.key());
                } catch (IOException error) {
                    failure = "FILE_DELETE_FAILED";
                }
            }
            if (failure != null) {
                jdbc.update("UPDATE print_notebook_file_deletions SET attempts=attempts+1, "
                                + "last_attempt_at=:now,last_failure=:failure WHERE id=:id",
                        parameters.addValue("now", LocalDateTime.now()).addValue("failure", failure));
                return false;
            }
            // If this DB commit fails after unlink, a retry treats the already-absent file as success.
            jdbc.update("DELETE FROM print_notebook_file_deletions WHERE id=:id", parameters);
            return true;
        }));
    }

    private Long requireAdmin() {
        authorization.assertIsAcademyAdmin();
        var context = TenantContext.current();
        if (context == null || context.academyId() == null || context.teacherId() == null) {
            throw new ForbiddenException("활성 학원 관리자 정보를 확인해주세요");
        }
        return context.academyId();
    }

    private record Candidate(Long id, Long academyId) {}
    private record CandidateFile(Long academyId, String key) {}
}
