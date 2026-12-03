package com.example.service.notebook;

import com.example.service.notebook.NotebookTypes.*;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.reactive.function.client.WebClient;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.assertj.core.api.Assertions.*;

class NotebookMathOnlyPipelineTest {
    @TempDir Path root;
    private static final Owner OWNER = new Owner("STUDENT",1L,1L,1L,"local-test","null");

    @Test void configuredKeyWithoutReferencesMakesOnlySolveAndMathRequests() throws Exception {
        var mapper=new ObjectMapper();
        var requests=new CopyOnWriteArrayList<JsonNode>();
        var paths=new CopyOnWriteArrayList<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            paths.add(exchange.getRequestURI().getPath());
            requests.add(mapper.readTree(exchange.getRequestBody().readAllBytes()));
            String content=requests.size()==1
                    ? "{\"readable\":true,\"question\":\"1+1?\",\"solution\":{\"title\":\"더하기\",\"steps\":[\"1+1=2\"],\"answer\":\"2\",\"diagram\":\"\"}}"
                    : "{\"verdict\":\"PASSED\",\"issues\":[]}";
            byte[] body=mapper.writeValueAsBytes(Map.of("choices",List.of(Map.of("finish_reason","stop","message",Map.of("content",content)))));
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(200,body.length);exchange.getResponseBody().write(body);exchange.close();
        });
        server.start();
        try {
            var client=WebClient.builder().baseUrl("http://127.0.0.1:"+server.getAddress().getPort()).build();
            var ai=new OpenAiNotebookPhotoAi(client,mapper,true,List.of());
            assertThat(ai.ready()).isTrue();
            assertThat(new OpenAiNotebookPhotoAi(client,mapper,false,List.of()).ready()).isFalse();
            var service=new HandwrittenSolutionService(ai,mapper,true,false,root.toString(),3,20,200,Clock.systemUTC());
            try {
                String id=service.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0).id();
                JobView result=null;
                for(int i=0;i<300;i++) {
                    result=service.status(OWNER,id);
                    if(Set.of(State.SUCCEEDED,State.FAILED,State.REVIEW_REQUIRED).contains(result.state()))break;
                    Thread.sleep(10);
                }
                assertThat(result.state()).isEqualTo(State.SUCCEEDED);
                assertThat(result.renderMode()).isEqualTo(RenderMode.CLIENT_HANDWRITING);
                assertThat(result.verification().stage()).isEqualTo(NotebookVerification.Stage.MATH);
                assertThat(result.verification().passed()).isTrue();
                assertThat(result.solution().answer()).isEqualTo("2");
                assertThat(result.imageAvailable()).isFalse();
                assertThat(result.verified()).isFalse();
                assertThat(paths).containsExactly("/v1/chat/completions","/v1/chat/completions");
                assertThat(ai.usage()).extracting(OpenAiNotebookPhotoAi.Usage::stage).containsExactly("solve","verify_math");
                for(var request:requests) {
                    assertThat(request.path("model").asText()).isEqualTo("gpt-6.1-sol");
                    assertThat(request.path("reasoning_effort").asText()).isEqualTo("low");
                    assertThat(request.path("store").asBoolean()).isFalse();
                    var content=request.path("messages").path(1).path("content");
                    assertThat(content.size()).isEqualTo(2);
                    assertThat(content.path(1).path("image_url").path("url").asText()).startsWith("data:image/jpeg;base64,");
                    assertThat(request.toString()).doesNotContain("reference-1","reference-2","gpt-image-2");
                }
            } finally {service.close();}
        } finally {server.stop(0);}
    }

    @Test void wrongVerificationStageCannotAuthorizeDirectComposition() throws Exception {
        var ai=new NotebookPhotoTrialServiceTest.FakeAi() {
            @Override public NotebookVerification.Report verifyMathReport(byte[] photo,NotebookPhotoAi.Draft draft) {
                verifyMath(photo,draft);
                return NotebookVerification.legacy(NotebookVerification.Stage.IMAGE,true);
            }
        };
        var service=new HandwrittenSolutionService(ai,new ObjectMapper(),true,false,root.toString(),3,20,200,Clock.systemUTC());
        try {
            String id=service.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0).id();
            JobView result=null;
            for(int i=0;i<300;i++) {
                result=service.status(OWNER,id);
                if(result.state()==State.FAILED)break;
                Thread.sleep(10);
            }
            assertThat(result.state()).isEqualTo(State.FAILED);
            assertThat(result.solution()).isNull();
            assertThat(result.renderMode()).isEqualTo(RenderMode.NONE);
            assertThat(result.verification().verdict()).isEqualTo(NotebookVerification.Verdict.INVALID_RESPONSE);
            assertThat(ai.calls).containsExactly("solve","math");
        } finally {service.close();}
    }
}
