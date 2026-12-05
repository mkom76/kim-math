package com.example.service.notebook;

import com.example.service.notebook.NotebookPhotoAi.Draft;
import com.example.service.notebook.NotebookTypes.Solution;
import com.example.service.notebook.NotebookVerification.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class NotebookDiagramPolicyTest {
    private Draft draft(String question, List<String> steps, String plan) {
        return new Draft(question,new Solution("풀이",steps,"답",plan));
    }
    @ParameterizedTest @NullAndEmptySource @ValueSource(strings={"필요 없음","그림 없음.","그림 불필요","NONE","N/A","없음\u200b"})
    void absentPlanCannotSatisfyAMultiStepSetExplanation(String plan) {
        var draft=draft("집합 X의 부분집합에서 A∩B와 B-A의 원소 관계를 구하시오.",
                List.of("조건 정리","원소 이동","첫째 경우","둘째 경우"),plan);
        assertThat(NotebookDiagramPolicy.hasPlan(draft)).isFalse();
        assertThat(NotebookDiagramPolicy.requiresDrawing(draft)).isTrue();
        var report=NotebookDiagramPolicy.missingPlanReport(draft);
        assertThat(report.passed()).isFalse();
        assertThat(report.issues().getFirst().category()).isEqualTo(Category.DIAGRAM);
        assertThat(report.issues().getFirst().reason()).contains("집합 관계","이미지 생성 전에");
    }
    @Test void shortSetCalculationMayRemainTextOnlyIncludingLatexRelations() {
        for(String question:List.of("집합 A∩B를 구하시오.","집합 A\\cap B를 구하시오.")) {
            var shortDraft=draft(question,List.of("두 집합에 공통으로 들어가는 원소는 2이므로 A∩B={2}이다."),"");
            assertThat(NotebookDiagramPolicy.requiresDrawing(shortDraft)).isFalse();
            assertThat(NotebookDiagramPolicy.missingPlanReport(shortDraft)).isNull();
            var longDraft=draft(question,List.of("조건","첫 경우","둘째 경우","결론"),"");
            assertThat(NotebookDiagramPolicy.missingPlanReport(longDraft)).isNotNull();
        }
    }
    @Test void lengthyProseRequiresAPlanButALongFormulaAloneDoesNot() {
        var longProse=draft("어떤 수의 성질을 설명하시오.",List.of("가".repeat(180)+" ".repeat(270)),"");
        assertThat(NotebookDiagramPolicy.missingPlanReport(longProse)).isNotNull();
        assertThat(NotebookDiagramPolicy.requiresDrawing(draft("식을 정리하시오.",List.of("x^2+".repeat(150)),""))).isFalse();
        assertThat(NotebookDiagramPolicy.requiresDrawing(draft("짧은 설명",List.of("가".repeat(179)+" ".repeat(271)),""))).isFalse();
        assertThat(NotebookDiagramPolicy.requiresDrawing(draft("짧은 설명",List.of("가".repeat(180)+" ".repeat(269)),""))).isFalse();
    }
    @Test void aRealPlanContainingTheWordAbsentStillRequiresDrawingEvidence() {
        var draft=draft("직각삼각형의 빗변을 구하시오.",List.of("피타고라스 정리를 쓴다."),"축척 없음이라고 표시하고 꼭짓점 A,B,C와 변의 길이 3,4,5를 그린다.");
        assertThat(NotebookDiagramPolicy.hasPlan(draft)).isTrue();
        assertThat(NotebookDiagramPolicy.missingPlanReport(draft)).isNull();
        assertThat(NotebookDiagramPolicy.requiresDrawing(draft)).isTrue();
    }
    @Test void independentObservationIsRequiredEvenWhenTheModelClaimsPassed() throws Exception {
        var mapper=new ObjectMapper();var pass=NotebookVerification.empty(Stage.IMAGE,Verdict.PASSED);
        assertThat(NotebookDiagramPolicy.checkImageEvidence(mapper.readTree("{\"diagram_present\":false}"),pass,true).verdict()).isEqualTo(Verdict.MISMATCH);
        for(String payload:List.of("{}","{\"diagram_present\":true}","{\"diagram_present\":\"true\",\"diagram_evidence\":\"오른쪽 원 그림\"}",
                "{\"diagram_present\":true,\"diagram_evidence\":\"있음\"}","{\"diagram_present\":true,\"diagram_evidence\":\"그림 없음\"}")) {
            var report=NotebookDiagramPolicy.checkImageEvidence(mapper.readTree(payload),pass,true);
            assertThat(report.verdict()).isEqualTo(Verdict.UNCERTAIN);
            assertThat(report.issues().getFirst().category()).isEqualTo(Category.DIAGRAM);
        }
        var observed=mapper.readTree("{\"diagram_present\":true,\"diagram_evidence\":\"아래 벤다이어그램의 공통 영역에 7,10이 있고 오른쪽에 3,4,5가 있다.\"}");
        assertThat(NotebookDiagramPolicy.checkImageEvidence(observed,pass,true)).isEqualTo(pass);
    }
    @Test void aFailedVerificationIsNeverOverriddenAndTextOnlySuccessStaysCompatible() throws Exception {
        var node=new ObjectMapper().readTree("{}");
        var failure=NotebookVerification.empty(Stage.IMAGE,Verdict.UNAVAILABLE);
        assertThat(NotebookDiagramPolicy.checkImageEvidence(node,failure,true)).isEqualTo(failure);
        var pass=NotebookVerification.empty(Stage.IMAGE,Verdict.PASSED);
        assertThat(NotebookDiagramPolicy.checkImageEvidence(node,pass,false)).isEqualTo(pass);
    }
}
