package com.example.service.notebook;

import com.example.service.notebook.NotebookPhotoAi.Draft;
import com.example.service.notebook.NotebookTypes.*;
import com.example.service.notebook.NotebookVerification.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;

/** Loopback-only request/release contract; these mocks do not measure a model's drawing accuracy. */
class NotebookDiagramContractTest {
    @TempDir Path root;
    private static final Owner OWNER = new Owner("STUDENT",1L,1L,1L,"diagram-test","null");
    private static final Draft GRAPH = new Draft("y=x²-1의 그래프를 이용해 x²-1≤0을 풀어라.",
            new Solution("그래프로 부등식 풀기",List.of("x²-1=(x-1)(x+1)이므로 x절편은 -1, 1이다.",
                    "위로 열린 그래프가 x축 이하인 구간을 수직선에 표시하면 -1≤x≤1이다."),"-1≤x≤1",
                    "둘째 단계: y=x²-1, 정의역 모든 실수. x,y축과 단위 눈금, 교점 (-1,0),(1,0), 꼭짓점 (0,-1), 위로 열린 포물선을 그린다. 두 교점 사이 x축 이하 부분을 옅게 표시한다. 수직선의 -1,1은 닫힌 점으로 잇는다."));
    private static final Draft SETS = new Draft("집합 X={1,2,3,4,5,6,7,8,9,10}의 부분집합 A,B에 대하여 n(A∩B)=2, n(B-A)=3이다. "
            + "p∈A∩B이면 (p+2)/3∈B-A이고 q∈B-A이면 q+3∈A이다. B-A의 원소 합의 최댓값은?",
            new Solution("집합의 원소 이동",List.of(
                    "P=A∩B, C=B-A라 두면 서로 겹치지 않고 원소 수는 각각 2,3이다.",
                    "p의 후보는 1,4,7,10이다. 1은 C에도 속하게 되어 불가능하다. 4와 10도 동시에 P에 속할 수 없다.",
                    "따라서 7∈P이고 3∈C이다. 또 6∈A이다. q+3∈A이므로 q≤7이고 6,7은 C에 속할 수 없다.",
                    "C는 {1,2,3,4,5}의 세 원소로 이루어져 합은 12 이하이다. A={6,7,8,10}, B={3,4,5,7,10}이면 조건을 모두 만족한다."),"12",
                    "마지막 단계 옆에 집합 A,B의 벤다이어그램을 그린다. A만의 영역에 6,8, 교집합에 7,10, B만의 영역에 3,4,5를 적는다. "
                    + "아래 원소 이동도에 7→3, 10→4를 (p+2)/3으로, 3→6, 4→7, 5→8을 q+3으로 표시한다."));
    static Stream<Draft> examples() {
        return Stream.of(GRAPH,SETS,
                new Draft("직각삼각형 ABC에서 ∠C=90°, AC=3, BC=4일 때 AB는?",
                        new Solution("빗변 구하기",List.of("그림에서 직각을 마주 보는 AB가 빗변이다.",
                                "AB²=3²+4²=25이고 길이는 양수이므로 AB=5이다."),"5",
                                "첫 단계: 축척 없는 모식도라고 표시한 삼각형 ABC. C에 직각 표시, AC에 3, BC에 4, 빗변 AB에 5를 적는다.")),
                new Draft("x²-3x+2=0을 풀어라.",new Solution("인수분해",List.of("(x-1)(x-2)=0이므로 x=1 또는 x=2이다."),"1 또는 2","")),
                new Draft("1+1은?",new Solution("덧셈",List.of("1+1=2이다."),"2","")));
    }
    static Stream<Report> rejectedDiagrams() {
        return Stream.of(Stage.MATH,Stage.IMAGE).flatMap(stage -> Stream.of(Verdict.MISMATCH,Verdict.UNCERTAIN)
                .map(verdict -> new Report(stage,verdict,List.of(new Issue(Category.DIAGRAM,"그래프의 꼭짓점",
                        "(0,-1)",verdict==Verdict.MISMATCH?"(0,1)":"",
                        verdict==Verdict.MISMATCH?"꼭짓점의 y좌표 부호가 다릅니다.":"꼭짓점의 좌표를 확인할 수 없습니다.")))));
    }
    private HandwrittenSolutionService service(NotebookPhotoAi ai) {
        return service(ai,"server-image");
    }
    private HandwrittenSolutionService service(NotebookPhotoAi ai,String mode) {
        return new HandwrittenSolutionService(ai,new ObjectMapper(),new MockEnvironment()
                .withProperty("app.solution-notebook.live.enabled","true")
                .withProperty("app.solution-notebook.live.usage-dir",root.toString())
                .withProperty("app.solution-notebook.live.render-mode",mode));
    }
    @Test void codeHandwritingKeepsTheSetProofAndDrawingsWithOnlyTwoRequests() throws Exception {
        var mapper=new ObjectMapper();
        var solution=mapper.readValue(java.nio.file.Files.readString(Path.of(
                "frontend/src/lib/__fixtures__/sets-notebook.json")),Solution.class);
        for(boolean hasDrawing:List.of(true,false)) {
            var candidate=hasDrawing?solution:new Solution(solution.title(),solution.steps(),solution.answer(),solution.diagram());
            var draft=new Draft(SETS.question(),candidate);
            try(var stub=new Stub(draft,null)) {
                var service=service(stub.provider(),"code-handwriting");
                try {
                    assertThat(service.configuration(OWNER).renderMode()).isEqualTo(RenderMode.CLIENT_HANDWRITING);
                    var result=complete(service,service.start(OWNER,stub.image,0).id());
                    assertThat(stub.requests).hasSize(2).allMatch(r->r.path().equals("/v1/chat/completions"));
                    assertThat(result.solution()).isEqualTo(candidate);
                    assertThat(result.imageAvailable()).isFalse(); // Bytes are composed locally, never from an AI image.
                    if(hasDrawing) {
                        assertThat(result.state()).isEqualTo(State.SUCCEEDED);
                        assertThat(result.renderMode()).isEqualTo(RenderMode.CLIENT_HANDWRITING);
                        assertThat(result.verification().stage()).isEqualTo(Stage.MATH);
                        assertThat(result.verification().passed()).isTrue();
                        assertThat(stub.text(1)).contains("drawings","도형 좌표","화살표","7, 10","3, 4, 5");
                    } else {
                        assertThat(result.state()).isEqualTo(State.REVIEW_REQUIRED);
                        assertThat(result.verification().issues().getFirst().category()).isEqualTo(Category.DIAGRAM);
                    }
                } finally {service.close();}
            }
        }
    }
    private JobView complete(HandwrittenSolutionService service,String id) throws Exception {
        for(int i=0;i<500;i++) {
            var job=service.status(OWNER,id);
            if(Set.of(State.SUCCEEDED,State.FAILED,State.REVIEW_REQUIRED).contains(job.state()))return job;
            Thread.sleep(10);
        }
        throw new AssertionError("Mock diagram pipeline did not complete");
    }
    @ParameterizedTest @MethodSource("examples")
    void verifiedGraphGeometryAndTextOnlyPlansReachTheRendererAndVerifier(Draft draft) throws Exception {
        try(var stub=new Stub(draft,null)) {
            var service=service(stub.provider());
            try {
                var result=complete(service,service.start(OWNER,stub.image,0).id());
                assertThat(result.state()).isEqualTo(State.SUCCEEDED);
                assertThat(result.solution()).isEqualTo(draft.solution());
                assertThat(result.renderMode()).isEqualTo(RenderMode.SERVER_IMAGE);
                assertThat(service.image(OWNER,result.id())).isEqualTo(stub.image);
                assertThat(stub.requests).hasSize(4);
                String verifiedData=stub.mapper.writeValueAsString(draft);
                assertThat(stub.text(0)).contains("설명이 길어지면","말과 수식","수직선","보조선","solution.diagram");
                assertThat(stub.text(1)).contains("그림 계획","좌표","길이","각도",verifiedData);
                assertThat(stub.requests.get(2).body()).contains("solution.diagram","관련 풀이 단계",verifiedData,"실제 손글씨")
                        .doesNotContain("좌표축·함수 그래프·장식");
                assertThat(stub.text(3)).contains("계획된 그림","DIAGRAM","UNCERTAIN",verifiedData)
                        .contains("diagram_present","diagram_evidence","실제 이미지","문장만 있는 것은 그림이 아니다")
                        .doesNotContain("그려져 있으면 실패로 판정하라");
            } finally {service.close();}
        }
    }
    @ParameterizedTest @NullAndEmptySource @ValueSource(strings={"필요 없음","그림 없음."})
    void aMissingRequiredSetDiagramStopsBeforeAnyImageCallAndKeepsVerifiedText(String plan) throws Exception {
        var draft=new Draft(SETS.question(),new Solution(SETS.solution().title(),SETS.solution().steps(),"12",plan));
        try(var stub=new Stub(draft,null)) {
            var service=service(stub.provider());
            try {
                var result=complete(service,service.start(OWNER,stub.image,0).id());
                assertThat(result.state()).isEqualTo(State.REVIEW_REQUIRED);
                assertThat(result.solution()).isEqualTo(draft.solution());
                assertThat(result.verification().issues().getFirst().category()).isEqualTo(Category.DIAGRAM);
                assertThat(result.message()).contains("그림 계획","검증된 풀이 텍스트");
                assertThat(result.imageAvailable()).isFalse();
                assertThat(result.verified()).isFalse();
                assertThatThrownBy(()->service.image(OWNER,result.id())).isInstanceOf(ResponseStatusException.class);
                assertThat(stub.requests).hasSize(2).allMatch(r->!r.path().equals("/v1/images/edits"));
                assertThatThrownBy(()->stub.provider().render(draft)).isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("그림 계획");
                assertThat(stub.requests).hasSize(2);
            } finally {service.close();}
        }
    }
    static Stream<Map<String,Object>> unconfirmedDrawings() {
        return Stream.of(Map.of(),Map.of("diagram_present",false,"diagram_evidence",""),
                Map.of("diagram_present",true),Map.of("diagram_present","true","diagram_evidence","오른쪽 원 그림"),
                Map.of("diagram_present",true,"diagram_evidence","있음"));
    }
    @Test void lengthyNonSetProseAlsoNeedsAPlanAndMathFailureStillTakesPrecedence() throws Exception {
        var draft=new Draft("함수의 증가와 감소를 설명하시오.",new Solution("함수의 변화",
                List.of("함수의 변화와 각 구간에서 값이 커지는지 작아지는지를 조건에 따라 비교한다. ".repeat(12)),"주어진 구간에서 증가한다.",""));
        var mathFailure=new Report(Stage.MATH,Verdict.UNCERTAIN,List.of(new Issue(Category.CONDITION,
                "정의역","문제의 구간","","정의역을 확인할 수 없습니다.")));
        for(Report rejection:Arrays.asList(null,mathFailure)) {
            try(var stub=new Stub(draft,rejection)) {
                var service=service(stub.provider());
                try {
                    var result=complete(service,service.start(OWNER,stub.image,0).id());
                    assertThat(stub.requests).hasSize(2);
                    assertThat(result.imageAvailable()).isFalse();
                    if(rejection==null) {
                        assertThat(result.state()).isEqualTo(State.REVIEW_REQUIRED);
                        assertThat(result.solution()).isEqualTo(draft.solution());
                        assertThat(result.verification().issues().getFirst().category()).isEqualTo(Category.DIAGRAM);
                    } else {
                        assertThat(result.state()).isEqualTo(State.FAILED);
                        assertThat(result.solution()).isNull();
                        assertThat(result.verification()).isEqualTo(mathFailure);
                    }
                } finally {service.close();}
            }
        }
    }
    @ParameterizedTest @MethodSource("unconfirmedDrawings")
    void passedVerdictCannotPublishADiagramWithoutAnActualObservation(Map<String,Object> observation) throws Exception {
        try(var stub=new Stub(SETS,null,observation)) {
            var service=service(stub.provider());
            try {
                var result=complete(service,service.start(OWNER,stub.image,0).id());
                assertThat(result.state()).isEqualTo(State.REVIEW_REQUIRED);
                assertThat(result.solution()).isEqualTo(SETS.solution());
                assertThat(result.verification().verdict()).isIn(Verdict.MISMATCH,Verdict.UNCERTAIN);
                assertThat(result.verification().issues().getFirst().category()).isEqualTo(Category.DIAGRAM);
                assertThat(result.imageAvailable()).isFalse();
                assertThat(result.verified()).isFalse();
                assertThatThrownBy(()->service.image(OWNER,result.id())).isInstanceOf(ResponseStatusException.class);
                assertThat(stub.requests).hasSize(4); // No regeneration or verification retry.
            } finally {service.close();}
        }
    }
    @Test void aShortSetIntersectionCanStillPublishWithoutADiagram() throws Exception {
        var draft=new Draft("집합 A={1,2}, B={2,3}의 교집합 A∩B는?",
                new Solution("공통 원소",List.of("공통 원소는 2이므로 A∩B={2}이다."),"{2}",""));
        try(var stub=new Stub(draft,null,Map.of())) {
            var service=service(stub.provider());
            try {
                var result=complete(service,service.start(OWNER,stub.image,0).id());
                assertThat(result.state()).isEqualTo(State.SUCCEEDED);
                assertThat(result.imageAvailable()).isTrue();
                assertThat(stub.requests).hasSize(4);
            } finally {service.close();}
        }
    }
    @ParameterizedTest @MethodSource("rejectedDiagrams")
    void incorrectOrUncertainDiagramPlansAndDrawingsAreNeverPublished(Report rejection) throws Exception {
        var candidate=rejection.stage()==Stage.MATH
                ? new Draft(GRAPH.question(),new Solution(GRAPH.solution().title(),GRAPH.solution().steps(),GRAPH.solution().answer(),"y=x²-1의 꼭짓점을 (0,1)에 표시한다."))
                : GRAPH;
        try(var stub=new Stub(candidate,rejection)) {
            var service=service(stub.provider());
            try {
                var result=complete(service,service.start(OWNER,stub.image,0).id());
                assertThat(result.verification()).isEqualTo(rejection);
                assertThat(result.imageAvailable()).isFalse();
                assertThat(result.verified()).isFalse();
                assertThat(result.renderMode()).isEqualTo(RenderMode.NONE);
                assertThatThrownBy(()->service.image(OWNER,result.id())).isInstanceOf(ResponseStatusException.class);
                if(rejection.stage()==Stage.MATH) {
                    assertThat(result.state()).isEqualTo(State.FAILED);
                    assertThat(result.solution()).isNull();
                    assertThat(stub.requests).hasSize(2).allMatch(r->!r.path().equals("/v1/images/edits"));
                } else {
                    assertThat(result.state()).isEqualTo(State.REVIEW_REQUIRED);
                    assertThat(result.solution()).isEqualTo(GRAPH.solution());
                    assertThat(stub.requests).hasSize(4);
                }
            } finally {service.close();}
        }
    }
    @Test void oversizedDiagramPlansStopBeforeMathVerificationOrRendering() throws Exception {
        var draft=new Draft("가상 문제",new Solution("제목",List.of("1+1=2"),"2","가".repeat(2001)));
        try(var stub=new Stub(draft,null)) {
            var service=service(stub.provider());
            try {
                var result=complete(service,service.start(OWNER,stub.image,0).id());
                assertThat(result.state()).isEqualTo(State.FAILED);
                assertThat(result.imageAvailable()).isFalse();
                assertThat(stub.requests).hasSize(1);
            } finally {service.close();}
        }
    }
    private record Request(String path,String body) {}
    private static final class Stub implements AutoCloseable {
        final ObjectMapper mapper=new ObjectMapper();
        final List<Request> requests=new CopyOnWriteArrayList<>();
        final byte[] image=NotebookPhotoTrialServiceTest.photo();
        final HttpServer server;
        Stub(Draft draft,Report rejection) throws Exception {
            this(draft,rejection,draft.solution().diagram()!=null&&!draft.solution().diagram().isBlank()
                    ? Map.of("diagram_present",true,"diagram_evidence","풀이 아래 그림의 점 이름과 수치 라벨, 연결선이 보인다.")
                    : Map.of("diagram_present",false,"diagram_evidence",""));
        }
        Stub(Draft draft,Report rejection,Map<String,Object> observation) throws Exception {
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                String path=exchange.getRequestURI().getPath();
                requests.add(new Request(path,new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));
                String response;
                if(path.equals("/v1/images/edits")) {
                    response=mapper.writeValueAsString(Map.of("data",List.of(Map.of("b64_json",Base64.getEncoder().encodeToString(image)))));
                } else {
                    var stage=requests.size()==2?Stage.MATH:Stage.IMAGE;
                    Object content=requests.size()==1?Map.of("readable",true,"question",draft.question(),"solution",draft.solution())
                            :rejection!=null&&rejection.stage()==stage?rejection:NotebookVerification.empty(stage,Verdict.PASSED);
                    if(requests.size()!=1&&stage==Stage.IMAGE) {
                        var fields=mapper.convertValue(content,new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});
                        fields.putAll(observation);
                        content=fields;
                    }
                    response=mapper.writeValueAsString(Map.of("choices",List.of(Map.of("finish_reason","stop","message",Map.of("content",mapper.writeValueAsString(content))))));
                }
                byte[] bytes=response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
            });
            server.start();
        }
        OpenAiNotebookPhotoAi provider() {
            return new OpenAiNotebookPhotoAi(WebClient.create("http://127.0.0.1:"+server.getAddress().getPort()),mapper,true,List.of(image,image,image));
        }
        String text(int index) throws Exception {
            return mapper.readTree(requests.get(index).body()).path("messages").path(1).path("content").path(0).path("text").asText();
        }
        public void close(){server.stop(0);}
    }
}
