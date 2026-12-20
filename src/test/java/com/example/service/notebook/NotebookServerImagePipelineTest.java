package com.example.service.notebook;

import com.example.service.notebook.NotebookTypes.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

class NotebookServerImagePipelineTest {
    @TempDir Path root;
    private static final Owner OWNER = new Owner("STUDENT",1L,1L,1L,"test","null");
    private MockEnvironment env() {
        return new MockEnvironment().withProperty("app.solution-notebook.live.enabled","true")
                .withProperty("app.solution-notebook.live.usage-dir",root.toString())
                .withProperty("app.solution-notebook.live.render-mode","server-image");
    }
    private HandwrittenSolutionService service(NotebookPhotoAi ai) {
        return new HandwrittenSolutionService(ai,new ObjectMapper(),env());
    }
    private JobView complete(HandwrittenSolutionService s,String id) throws Exception {
        for(int i=0;i<300;i++) {
            var result=s.status(OWNER,id);
            if(Set.of(State.SUCCEEDED,State.FAILED,State.REVIEW_REQUIRED).contains(result.state()))return result;
            Thread.sleep(10);
        }
        throw new AssertionError("Server image pipeline did not complete");
    }
    @Test void verifiedServerImageIsReturnedWithoutClientCompositionAndRemainsOwnerBound() throws Exception {
        var ai=new NotebookPhotoTrialServiceTest.FakeAi();var s=service(ai);
        try {
            assertThat(s.configuration(OWNER).renderMode()).isEqualTo(RenderMode.SERVER_IMAGE);
            assertThat(s.configuration(OWNER).notice()).contains("필체 참고 자료","생성 이미지");
            var result=complete(s,s.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0).id());
            assertThat(result.state()).isEqualTo(State.SUCCEEDED);
            assertThat(result.renderMode()).isEqualTo(RenderMode.SERVER_IMAGE);
            assertThat(result.imageAvailable()).isTrue();
            assertThat(result.verified()).isTrue();
            assertThat(result.verification().stage()).isEqualTo(NotebookVerification.Stage.IMAGE);
            assertThat(s.image(OWNER,result.id())).isEqualTo(NotebookPhotoTrialServiceTest.photo());
            assertThat(ai.calls).containsExactly("solve","math","render","image");
            for(var other:List.of(new Owner("STUDENT",2L,1L,1L,"test","null"),new Owner("STUDENT",1L,2L,1L,"test","null"),
                    new Owner("STUDENT",1L,1L,2L,"test","null"),new Owner("STUDENT",1L,1L,1L,"other","null"))) {
                assertThatThrownBy(()->s.image(other,result.id())).isInstanceOf(ResponseStatusException.class);
            }
            assertThat(s.configuration(OWNER).remainingToday()).isEqualTo(2);
            s.delete(OWNER,result.id());
            assertThatThrownBy(()->s.image(OWNER,result.id())).isInstanceOf(ResponseStatusException.class);
        } finally {s.close();}
    }
    @Test void mathematicalFailureNeverRequestsAnImage() throws Exception {
        var ai=new NotebookPhotoTrialServiceTest.FakeAi();ai.math=false;var s=service(ai);
        try {
            var result=complete(s,s.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0).id());
            assertThat(result.state()).isEqualTo(State.FAILED);
            assertThat(result.solution()).isNull();
            assertThat(ai.calls).containsExactly("solve","math");
        } finally {s.close();}
    }
    @Test void failedUncertainMissingOrWrongStageImageReportsReleaseOnlyVerifiedText() throws Exception {
        for(String outcome:List.of("MISMATCH","UNCERTAIN","NULL","WRONG_STAGE")) {
            Path dir=root.resolve(outcome);java.nio.file.Files.createDirectories(dir);
            var ai=new NotebookPhotoTrialServiceTest.FakeAi() {
                @Override public NotebookVerification.Report verifyImageReport(byte[] pixels,NotebookPhotoAi.Draft draft) {
                    calls.add("image");
                    if(outcome.equals("NULL"))return null;
                    if(outcome.equals("WRONG_STAGE"))return NotebookVerification.legacy(NotebookVerification.Stage.MATH,true);
                    return NotebookVerification.empty(NotebookVerification.Stage.IMAGE,NotebookVerification.Verdict.valueOf(outcome));
                }
            };
            var s=new HandwrittenSolutionService(ai,new ObjectMapper(),env().withProperty("app.solution-notebook.live.usage-dir",dir.toString()));
            try {
                var result=complete(s,s.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0).id());
                assertThat(result.state()).isEqualTo(State.REVIEW_REQUIRED);
                assertThat(result.solution().answer()).isEqualTo("2");
                assertThat(result.imageAvailable()).isFalse();
                assertThat(result.verified()).isFalse();
                assertThat(result.renderMode()).isEqualTo(RenderMode.NONE);
                assertThat(result.verification().stage()).isEqualTo(NotebookVerification.Stage.IMAGE);
                assertThatThrownBy(()->s.image(OWNER,result.id())).isInstanceOf(ResponseStatusException.class);
                assertThat(ai.calls).containsExactly("solve","math","render","image");
            } finally {s.close();}
        }
    }
    @Test void renderFailureIsNotRetriedAndPreservesVerifiedTextWithoutLeakingProviderErrors() throws Exception {
        var ai=new NotebookPhotoTrialServiceTest.FakeAi();ai.renderFail=true;var s=service(ai);
        try {
            var result=complete(s,s.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0).id());
            assertThat(result.state()).isEqualTo(State.REVIEW_REQUIRED);
            assertThat(result.solution().answer()).isEqualTo("2");
            assertThat(result.imageAvailable()).isFalse();
            assertThat(result.message()).doesNotContain("private");
            assertThat(ai.calls).containsExactly("solve","math","render");
            assertThat(s.configuration(OWNER).remainingToday()).isEqualTo(2);
        } finally {s.close();}
    }
    @Test void missingApprovedReferencesCannotStartOrConsumeQuota() throws Exception {
        var ai=new NotebookPhotoTrialServiceTest.FakeAi() {@Override public boolean imageReady(){return false;}};
        var s=service(ai);
        try {
            assertThat(s.configuration(OWNER).ready()).isFalse();
            assertThatThrownBy(()->s.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0)).isInstanceOf(ResponseStatusException.class);
            assertThat(ai.calls).isEmpty();
        } finally {s.close();}
        var enabled=new HandwrittenSolutionService(new NotebookPhotoTrialServiceTest.FakeAi(),new ObjectMapper(),env());
        try {assertThat(enabled.configuration(OWNER).remainingToday()).isEqualTo(3);}finally{enabled.close();}
    }
    @Test void cancellationDuringRenderingStopsImageVerificationAndClearsReturnedPixels() throws Exception {
        var renderEntered=new CountDownLatch(1);var renderReleased=new CountDownLatch(1);
        byte[] generated=NotebookPhotoTrialServiceTest.photo();
        var ai=new NotebookPhotoTrialServiceTest.FakeAi() {
            @Override public byte[] render(NotebookPhotoAi.Draft draft) {
                calls.add("render");renderEntered.countDown();
                try {renderReleased.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}
                return generated;
            }
        };
        var s=service(ai);
        try {
            var result=s.start(OWNER,NotebookPhotoTrialServiceTest.photo(),0);
            assertThat(renderEntered.await(2,TimeUnit.SECONDS)).isTrue();
            s.delete(OWNER,result.id());renderReleased.countDown();
            for(int i=0;i<100 && Arrays.stream(toInts(generated)).anyMatch(v->v!=0);i++)Thread.sleep(10);
            assertThat(ai.calls).containsExactly("solve","math","render");
            assertThat(generated).containsOnly((byte)0);
        } finally {renderReleased.countDown();s.close();}
    }
    private int[] toInts(byte[] bytes) {int[] result=new int[bytes.length];for(int i=0;i<bytes.length;i++)result[i]=bytes[i];return result;}
}
