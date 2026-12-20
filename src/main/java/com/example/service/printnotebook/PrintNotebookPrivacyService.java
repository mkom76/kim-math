package com.example.service.printnotebook;

import com.example.dto.PrintNotebookPurgeImpactDto;
import com.example.dto.StudentPrivacyPurgeRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Inventory for snapshots which intentionally have no student FK. Never unlinks files in a purge transaction. */
@Service
@RequiredArgsConstructor
public class PrintNotebookPrivacyService {
    private static final int PAGE_SIZE = 10;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PrintNotebookFileDeletionService fileDeletions;

    public record JobRef(String id, String payloadHash, String artifactKey, String artifactHash,
                         long studentCopies, long otherStudentCopies) {}
    public record Plan(PrintNotebookPurgeImpactDto impact, List<JobRef> jobs, List<String> blockers) {}
    private record Row(String id, String payload, String artifactKey, String artifactHash) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Plan plan(Long academyId, List<Long> studentIds, boolean lock) {
        Set<Long> targets = Set.copyOf(studentIds);
        List<JobRef> affected = new ArrayList<>();
        Set<String> blockers = new LinkedHashSet<>();
        String after = "";
        // Bounded JDBC pages avoid retaining every large JSON payload in the JPA persistence context.
        while (true) {
            var parameters = new MapSqlParameterSource("academyId", academyId).addValue("after", after);
            List<Row> page = jdbc.query("SELECT id,payload,artifact_key,artifact_hash FROM print_notebook_jobs "
                            + "WHERE academy_id=:academyId AND id>:after ORDER BY id LIMIT " + PAGE_SIZE,
                    parameters, (row, index) -> new Row(row.getString(1), row.getString(2),
                            row.getString(3), row.getString(4)));
            for (Row row : page) {
                JobRef reference = inspect(row, targets, blockers);
                if (reference != null) affected.add(reference);
            }
            if (page.size() < PAGE_SIZE) break;
            after = page.getLast().id();
        }
        if (lock) {
            List<JobRef> locked = new ArrayList<>();
            for (JobRef reference : affected) {
                var parameters = new MapSqlParameterSource("academyId", academyId).addValue("id", reference.id());
                var rows = jdbc.query("SELECT id,payload,artifact_key,artifact_hash FROM print_notebook_jobs "
                                + "WHERE academy_id=:academyId AND id=:id FOR UPDATE", parameters,
                        (row, index) -> new Row(row.getString(1), row.getString(2), row.getString(3), row.getString(4)));
                if (!rows.isEmpty()) {
                    var current = inspect(rows.getFirst(), targets, blockers);
                    if (current != null) locked.add(current);
                }
            }
            affected = locked;
        }
        List<String> keys = affected.stream().map(JobRef::artifactKey).filter(java.util.Objects::nonNull)
                .distinct().sorted().toList();
        if (!keys.isEmpty()) {
            var parameters = new MapSqlParameterSource("keys", keys)
                    .addValue("jobIds", affected.stream().map(JobRef::id).toList());
            Long outside = jdbc.queryForObject("SELECT COUNT(*) FROM print_notebook_jobs "
                    + "WHERE artifact_key IN (:keys) AND id NOT IN (:jobIds)", parameters, Long.class);
            if (outside != null && outside > 0) {
                blockers.add("서버 ZIP이 다른 제작 작업에서도 참조되어 자동 파기할 수 없습니다. 저장 상태를 점검해주세요");
            }
            Long queued = jdbc.queryForObject("SELECT COUNT(*) FROM print_notebook_file_deletions "
                    + "WHERE artifact_key IN (:keys)", parameters, Long.class);
            if (queued != null && queued > 0) {
                blockers.add("제작 작업과 파일 삭제 대기가 중복되어 저장 상태를 먼저 점검해야 합니다");
            }
        }
        String revision;
        try {
            revision = PrintFiles.hash(mapper.writeValueAsBytes(List.of(academyId,
                    studentIds.stream().sorted().toList(), affected)));
        } catch (Exception error) {
            throw new IllegalStateException("HWPX 파기 미리보기를 만들 수 없습니다", error);
        }
        var impact = new PrintNotebookPurgeImpactDto(revision, affected.size(),
                affected.stream().mapToLong(JobRef::studentCopies).sum(), keys.size(),
                affected.stream().filter(job -> job.otherStudentCopies() > 0).count(),
                affected.stream().mapToLong(JobRef::otherStudentCopies).sum());
        return new Plan(impact, List.copyOf(affected), List.copyOf(blockers));
    }

    private JobRef inspect(Row row, Set<Long> targets, Set<String> blockers) {
        try {
            var payload = mapper.readTree(row.payload());
            var version = payload.get("schema_version");
            var students = payload.get("students");
            if (version == null || !version.isIntegralNumber() || !version.canConvertToInt()
                    || (version.intValue() != 1 && version.intValue() != 2)
                    || students == null || !students.isArray() || students.size() > 100) {
                throw new IllegalArgumentException("Unknown snapshot schema");
            }
            long matches = 0;
            for (var student : students) {
                var id = student.get("student_id");
                if (id == null || !id.isTextual() || !id.textValue().matches("[1-9][0-9]{0,18}")) {
                    throw new IllegalArgumentException("Invalid snapshot student ID");
                }
                if (targets.contains(Long.valueOf(id.textValue()))) matches++;
            }
            if (matches == 0) return null;
            if (row.artifactKey() != null && !PrintFiles.validKey(row.artifactKey())) {
                blockers.add("파기 대상 서버 ZIP 식별자가 올바르지 않아 저장 상태를 먼저 점검해야 합니다");
            }
            return new JobRef(row.id(), PrintFiles.hash(row.payload().getBytes(StandardCharsets.UTF_8)),
                    row.artifactKey(), row.artifactHash(), matches, students.size() - matches);
        } catch (Exception error) {
            // A corrupt/unrecognized snapshot could conceal the target. Do not certify a partial inventory.
            blockers.add("학원 내 HWPX 제작 복사본을 해석할 수 없어 파기 범위를 확인할 수 없습니다. 저장 상태를 점검해주세요");
            return null;
        }
    }

    public void assertConfirmation(Plan plan, StudentPrivacyPurgeRequest request) {
        var impact = plan.impact();
        if (impact.jobs() > 0 && !request.printNotebookAcknowledged()) {
            throw new IllegalArgumentException("HWPX 제작 복사본과 공유 ZIP 전체 파기 범위를 별도로 확인해주세요");
        }
        if ((impact.jobs() > 0 || request.printNotebookRevision() != null)
                && !impact.revision().equals(request.printNotebookRevision())) {
            throw new IllegalArgumentException("HWPX 제작 대상이 변경되었습니다. 새 미리보기를 확인해주세요");
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String erase(Long academyId, Plan plan) {
        var keys = plan.jobs().stream().map(JobRef::artifactKey).filter(java.util.Objects::nonNull)
                .distinct().sorted().toList();
        String batchId = keys.isEmpty() ? null : UUID.randomUUID().toString();
        if (batchId != null) fileDeletions.enqueue(academyId, batchId, keys);
        for (JobRef job : plan.jobs()) {
            int deleted = jdbc.update("DELETE FROM print_notebook_jobs WHERE academy_id=:academyId AND id=:id",
                    new MapSqlParameterSource("academyId", academyId).addValue("id", job.id()));
            if (deleted != 1) throw new IllegalStateException("제작 작업이 변경되었습니다. 새 미리보기를 확인해주세요");
        }
        return batchId;
    }
}
