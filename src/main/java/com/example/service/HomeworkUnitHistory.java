package com.example.service;

import com.example.dto.HomeworkRound;
import com.example.entity.*;
import com.example.repository.*;
import com.example.repository.HomeworkPdfQuestionRepository.TypeRow;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

import static com.example.service.HomeworkFeedbackAnalysis.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HomeworkUnitHistory {
    private final HomeworkPdfImportRepository imports;
    private final HomeworkPdfQuestionRepository questions;
    private final StudentHomeworkRepository progress;
    private final ObjectMapper mapper;

    private record Path(String subject, String unit, String middle, String type) {}
    private static final Path UNKNOWN = new Path("", "", "", "");

    private Path path(TypeRow row) {
        if (row.getConfirmedTypeId() == null || row.getTypePathSnapshot() == null) return UNKNOWN;
        try {
            var json = mapper.readTree(row.getTypePathSnapshot());
            if (json == null || !json.isArray() || json.size() != 4) return UNKNOWN;
            for (var part : json) if (!part.isTextual() || part.asText().isBlank()) return UNKNOWN;
            return new Path(json.get(0).asText().strip(), json.get(1).asText().strip(),
                    json.get(2).asText().strip(), json.get(3).asText().strip());
        } catch (JsonProcessingException ignored) {
            return UNKNOWN;
        }
    }

    // The caller supplies only records visible in the current view.
    public Map<Long, HomeworkRound> rounds(List<StudentHomework> scope) {
        var graded = scope.stream().filter(r -> r.getIncorrectCount() != null).toList();
        if (graded.isEmpty()) return Map.of();
        var ids = graded.stream().map(r -> r.getHomework().getId()).distinct().toList();
        var jobs = new HashMap<Long, String>();
        imports.findByHomeworkIdIn(ids).stream().filter(j -> "REGISTERED".equals(j.getState()))
                .forEach(j -> jobs.put(j.getHomeworkId(), j.getId()));
        if (jobs.isEmpty()) return Map.of();
        var rows = questions.findByImportIdInOrderByImportIdAscPositionAsc(jobs.values()).stream()
                .collect(Collectors.groupingBy(TypeRow::getImportId));
        var result = new HashMap<Long, HomeworkRound>();
        for (var r : graded) {
            var items = rows.get(jobs.get(r.getHomework().getId()));
            if (items == null) continue;
            var round = summarize(r, items);
            if (round != null) result.put(r.getId(), round);
        }
        return result;
    }

    HomeworkRound summarize(StudentHomework r, List<TypeRow> rows) {
        if (!Objects.equals(r.getHomework().getQuestionCount(), rows.size())) return null;
        var printed = new HashSet<String>();
        var aliases = new HashMap<String, List<String>>();
        for (var row : rows) {
            var n = row.getSourceNumber();
            if (n == null || !printed.add(n)) return null;
            aliases.computeIfAbsent(numericKey(n), k -> new ArrayList<>()).add(n);
        }
        var invalid = new HashSet<String>();
        var wrong = matchNumbers(r.getIncorrectQuestions(), printed, aliases, invalid);
        var skipped = matchNumbers(r.getUnsolvedQuestions(), printed, aliases, invalid);
        if (!invalid.isEmpty() || !Collections.disjoint(wrong.keySet(), skipped.keySet())
                || wrong.size() != r.getIncorrectCount()
                || skipped.size() != Objects.requireNonNullElse(r.getUnsolvedCount(), 0)) return null;

        var groups = rows.stream().collect(Collectors.groupingBy(this::path, LinkedHashMap::new,
                Collectors.mapping(TypeRow::getSourceNumber, Collectors.toList())));
        var subjects = groups.keySet().stream().map(Path::subject).filter(s -> !s.isEmpty()).distinct().toList();
        if (subjects.size() != 1) return null;
        var parts = new ArrayList<HomeworkRound.Part>();
        groups.forEach((key, numbers) -> {
            int skip = (int) numbers.stream().filter(skipped::containsKey).count();
            var mistakes = numbers.stream().map(wrong::get).filter(Objects::nonNull).toList();
            parts.add(new HomeworkRound.Part(key.unit(), key.middle(), key.type(), numbers.size()-skip, skip, mistakes));
        });
        var date = r.getLesson() == null ? null : r.getLesson().getLessonDate();
        if (date == null) date = r.getHomework().getDueDate();
        if (date == null && r.getCreatedAt() != null) date = r.getCreatedAt().toLocalDate();
        return new HomeworkRound(subjects.getFirst(), date, parts);
    }

    public String insight(Long studentId, Lesson lesson, Long currentId) {
        if (currentId == null || lesson.getAcademyClass() == null || lesson.getLessonDate() == null
                || lesson.getAcademy() == null) return "";
        var classId = lesson.getAcademyClass().getId();
        var scope = progress.findByStudentIdAndHomeworkAcademyClassId(studentId, classId).stream()
                .filter(r -> r.getLesson() != null && r.getLesson().getAcademyClass() != null
                        && classId.equals(r.getLesson().getAcademyClass().getId())
                        && r.getLesson().getAcademy() != null
                        && lesson.getAcademy().getId().equals(r.getLesson().getAcademy().getId()))
                .filter(r -> currentId.equals(r.getId()) ? lesson.getId().equals(r.getLesson().getId())
                        : r.getLesson().getLessonDate() != null
                        && r.getLesson().getLessonDate().isBefore(lesson.getLessonDate()))
                .sorted(Comparator.comparing((StudentHomework r) -> r.getLesson().getLessonDate())
                        .thenComparing(StudentHomework::getId).reversed()).toList();
        var data = rounds(scope);
        var current = data.get(currentId);
        if (current == null) return "";
        return context(scope.stream().map(r -> data.get(r.getId())).filter(Objects::nonNull)
                .filter(h -> current.subject().equals(h.subject())).limit(4).toList());
    }

    static String context(List<HomeworkRound> recent) {
        if (recent.size() < 2) return "";
        record Topic(String unit, String middle) {}
        var attempted = new HashMap<Topic, Integer>();
        var repeats = new LinkedHashMap<Topic, Integer>();
        for (var round : recent) {
            var missed = new LinkedHashSet<Topic>();
            for (var p : round.parts()) {
                if (p.middle().isEmpty()) continue;
                var key = new Topic(p.unit(), p.middle());
                attempted.merge(key, p.attempted(), Integer::sum);
                if (!p.wrong().isEmpty()) missed.add(key);
            }
            missed.forEach(key -> repeats.merge(key, 1, Integer::sum));
        }
        var topics = repeats.keySet().stream().filter(k -> repeats.get(k) >= 2 && attempted.get(k) >= 10)
                .sorted(Comparator.comparingInt((Topic k) -> repeats.get(k)).reversed()).limit(3)
                .map(k -> k.unit() + " / " + k.middle()).collect(Collectors.joining(", "));
        if (topics.isEmpty()) return "";
        return "\n[숙제 누적 참고] 이번 수업까지 같은 과목 최근 " + recent.size() + "회 중 여러 회차에 오답이 나온 유형은 "
                + topics + "입니다. 이번 숙제에서 확인된 오답과 관련될 때만 공통 보완점과 다음 학습 계획을 학부모께 자연스러운 문장으로 전하세요. "
                + "누적 기록을 오늘 틀린 것으로 표현하거나 수치 나열, 원인 단정, 풀이 설명은 하지 마세요.\n";
    }
}
