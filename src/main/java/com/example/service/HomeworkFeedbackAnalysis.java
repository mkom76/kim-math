package com.example.service;

import com.example.dto.DailyFeedbackDto.*;
import com.example.entity.HomeworkPdfQuestion;
import com.example.repository.HomeworkPdfImportRepository;
import com.example.repository.HomeworkPdfQuestionRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
@RequiredArgsConstructor
class HomeworkFeedbackAnalysis {
    private final HomeworkPdfImportRepository imports;
    private final HomeworkPdfQuestionRepository questions;
    private final ObjectMapper mapper;

    // Only called with the student's assigned homework for the authorized lesson.
    HomeworkAnalysis analyze(HomeworkSummary h) {
        if (h.getIncorrectCount() == null || h.getCompletion() == null || h.getHomeworkId() == null) return null;
        return imports.findByHomeworkIdIn(List.of(h.getHomeworkId())).stream()
                .filter(job -> "REGISTERED".equals(job.getState()))
                .findFirst().map(job -> summarize(h, questions.findByImportIdOrderByPositionAsc(job.getId())))
                .orElse(null);
    }

    private static Set<String> numbers(String value) {
        Set<String> result = new LinkedHashSet<>();
        if (value != null) for (String token : value.split(",")) {
            if (!token.isBlank()) result.add(token.strip());
        }
        return result;
    }

    private String label(HomeworkPdfQuestion row) {
        if (row.getConfirmedTypeId() == null || row.getTypePathSnapshot() == null) return null;
        try {
            var path = mapper.readTree(row.getTypePathSnapshot());
            if (path != null && path.isArray() && path.size() == 4 && path.get(3).isTextual()) {
                String leaf = path.get(3).asText().strip();
                if (!leaf.isEmpty()) return leaf;
            }
        } catch (JsonProcessingException ignored) {
            // A missing historical label must not prevent opening feedback.
        }
        return null;
    }

    HomeworkAnalysis summarize(HomeworkSummary h, List<HomeworkPdfQuestion> rows) {
        var wrong = numbers(h.getIncorrectQuestions());
        var skipped = numbers(h.getUnsolvedQuestions());
        var unmatched = new LinkedHashSet<>(wrong);
        unmatched.addAll(skipped);
        // The teacher enters printed numbers, which can differ from PDF row positions.
        var unclassified = new ArrayList<String>();
        var totals = new HashMap<String,Integer>();
        var errors = new LinkedHashMap<String,List<String>>();
        var labels = new HashMap<String,String>();
        var seen = new HashSet<String>();
        for (var row : rows) {
            String n = row.getSourceNumber();
            if (!seen.add(n)) return null;
            unmatched.remove(n);
            if (skipped.contains(n)) continue;
            String name = label(row);
            if (name == null) {
                if (wrong.contains(n)) unclassified.add(n);
                continue;
            }
            String id = row.getConfirmedTypeId();
            totals.merge(id, 1, Integer::sum);
            labels.put(id, name);
            if (wrong.contains(n)) errors.computeIfAbsent(id, key -> new ArrayList<>()).add(n);
        }
        boolean incomplete = !unmatched.isEmpty() || !Collections.disjoint(wrong, skipped)
                || !Objects.equals(h.getQuestionCount(), rows.size()) || wrong.size() != h.getIncorrectCount()
                || skipped.size() != Objects.requireNonNullElse(h.getUnsolvedCount(), 0);
        var types = new ArrayList<TypeMistakes>();
        errors.forEach((id, nums) -> {
            int count = totals.get(id);
            types.add(new TypeMistakes(labels.get(id), nums, incomplete ? null : count,
                    incomplete ? null : count - nums.size()));
        });
        types.sort(Comparator.comparingInt((TypeMistakes item) -> item.numbers().size()).reversed());
        int attempted = rows.size() - skipped.size();
        return new HomeworkAnalysis(incomplete ? null : attempted, incomplete ? null : attempted - wrong.size(),
                types, unclassified, List.copyOf(unmatched), incomplete);
    }
}
