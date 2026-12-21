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

    // Normalize only decimal labels. Never interpret a chapter label or a row position as a number.
    private static String numericKey(String value) {
        return value.matches("[0-9]+") ? value.replaceFirst("^0+(?!$)", "") : value;
    }

    private static Map<String, String> matchNumbers(String value, Set<String> printed,
                                                    Map<String, List<String>> aliases, Set<String> unmatched) {
        var matched = new LinkedHashMap<String, String>();
        if (value == null) return matched;
        for (String token : value.split(",")) {
            String input = token.strip();
            if (input.isEmpty()) continue;
            var candidates = aliases.getOrDefault(numericKey(input), List.of());
            String number = printed.contains(input) ? input : candidates.size() == 1 ? candidates.getFirst() : null;
            if (number == null || matched.putIfAbsent(number, input) != null) unmatched.add(input);
        }
        return matched;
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
        var printed = new HashSet<String>();
        var aliases = new HashMap<String, List<String>>();
        for (var row : rows) {
            String number = row.getSourceNumber();
            if (number == null || !printed.add(number)) return null;
            aliases.computeIfAbsent(numericKey(number), ignored -> new ArrayList<>()).add(number);
        }
        var unmatched = new LinkedHashSet<String>();
        var wrong = matchNumbers(h.getIncorrectQuestions(), printed, aliases, unmatched);
        var skipped = matchNumbers(h.getUnsolvedQuestions(), printed, aliases, unmatched);
        var unclassified = new ArrayList<String>();
        var totals = new HashMap<String,Integer>();
        var errors = new LinkedHashMap<String,List<String>>();
        var labels = new HashMap<String,String>();
        for (var row : rows) {
            String n = row.getSourceNumber();
            if (skipped.containsKey(n)) {
                if (wrong.containsKey(n)) unmatched.add(wrong.get(n));
                continue;
            }
            String name = label(row);
            if (name == null) {
                if (wrong.containsKey(n)) unclassified.add(wrong.get(n));
                continue;
            }
            String id = row.getConfirmedTypeId();
            totals.merge(id, 1, Integer::sum);
            labels.put(id, name);
            if (wrong.containsKey(n)) errors.computeIfAbsent(id, key -> new ArrayList<>()).add(wrong.get(n));
        }
        boolean incomplete = !unmatched.isEmpty()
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
