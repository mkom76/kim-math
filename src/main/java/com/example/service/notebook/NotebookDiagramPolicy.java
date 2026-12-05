package com.example.service.notebook;

import com.example.service.notebook.NotebookPhotoAi.Draft;
import com.example.service.notebook.NotebookVerification.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Server-side output requirements; no additional AI request or persistence of input/output. */
final class NotebookDiagramPolicy {
    static final int LONG_TEXT_CHARACTERS = 450;
    static final int LONG_KOREAN_CHARACTERS = 180;
    static final int SET_RELATION_STEPS = 4;
    private static final Pattern SET_RELATION = Pattern.compile("∩|∪|∈|∉|교집합|차집합|합집합|\\\\(?:cap|cup|in|setminus)\\b");
    private static final Set<String> NO_PLAN = Set.of("", "없음", "없다", "필요없음", "필요하지않음", "불필요", "불필요함",
            "그림없음", "그림불필요", "그림필요없음", "그림은필요없음", "그림은필요하지않음", "none", "na", "null", "notneeded");
    private NotebookDiagramPolicy() {}

    static boolean hasPlan(Draft draft) {
        String plan = draft.solution().diagram();
        if (plan == null) return false;
        return !NO_PLAN.contains(normalize(plan));
    }

    static String requirementReason(Draft draft) {
        var steps = draft.solution().steps();
        if (steps.size() >= SET_RELATION_STEPS && draft.question().contains("집합") && SET_RELATION.matcher(draft.question()).find())
            return "여러 단계로 설명하는 집합 관계에는 벤다이어그램이나 원소 이동 관계도가 필요합니다.";
        String explanation = String.join("", steps);
        long korean = explanation.codePoints().filter(c -> c >= 0xAC00 && c <= 0xD7A3).count();
        if (explanation.length() >= LONG_TEXT_CHARACTERS && korean >= LONG_KOREAN_CHARACTERS)
            return "말로 된 설명이 길어 관계를 보여주는 그림과 핵심 문장으로 정리해야 합니다.";
        return "";
    }

    static boolean requiresDrawing(Draft draft) {return hasPlan(draft) || !requirementReason(draft).isEmpty();}

    static Report missingPlanReport(Draft draft) {
        String reason = requirementReason(draft);
        if (reason.isEmpty() || hasPlan(draft)) return null;
        return diagramIssue(Verdict.MISMATCH, "그림 계획", "풀이 단계와 연결된 구체적인 그림 계획", "",
                reason + " 그림 계획을 확인하지 못해 이미지 생성 전에 중단했습니다.");
    }

    static Report checkImageEvidence(JsonNode node, Report report, boolean required) {
        if (!required || !report.passed()) return report;
        JsonNode present = node.path("diagram_present");
        if (present.isBoolean() && !present.booleanValue())
            return diagramIssue(Verdict.MISMATCH, "해설 이미지의 그림", "검증된 그림 계획에 해당하는 실제 그림", "그림 없음",
                    "그림이 필요하지만 이미지 검증에서 실제 그림이 없다고 확인했습니다.");
        String evidence = evidence(node.path("diagram_evidence"));
        if (!present.isBoolean() || evidence.isEmpty())
            return diagramIssue(Verdict.UNCERTAIN, "해설 이미지의 그림", "실제 그림의 위치와 보이는 라벨·배치 확인", "",
                    "통과 응답만으로는 그림 포함을 확인할 수 없습니다. 그림 존재 여부와 관찰 근거가 필요합니다.");
        return report;
    }

    private static String evidence(JsonNode node) {
        if (!node.isTextual()) return "";
        String text = node.textValue().strip();
        if (text.isBlank() || text.length() > 400 || text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')) return "";
        String normalized = normalize(text);
        if (NO_PLAN.contains(normalized) || Set.of("있음", "있다", "그림있음", "yes", "true", "present").contains(normalized)) return "";
        return text;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{P}\\p{Z}\\p{Cf}]+", "");
    }

    private static Report diagramIssue(Verdict verdict, String location, String expected, String observed, String reason) {
        return new Report(Stage.IMAGE, verdict, List.of(new Issue(Category.DIAGRAM, location, expected, observed, reason)));
    }
}
