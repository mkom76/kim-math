package com.example.service.homeworkpdf;

import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static com.example.service.homeworkpdf.PdfTypes.*;
import static org.assertj.core.api.Assertions.*;

class HomeworkPdfParallelAnalysisTest {
    @Test void seventy_questions_complete_out_of_order_but_merge_in_original_order() throws Exception {
        var entered=new CountDownLatch(7);var prepared=new AtomicInteger();
        var releases=new Semaphore[7];var completed=new Semaphore(0);
        for(int i=0;i<7;i++)releases[i]=new Semaphore(0);
        var progress=new CopyOnWriteArrayList<Integer>();
        HomeworkPdfAi ai=new HomeworkPdfAi() {
            public boolean ready(){return true;}public String model(){return "test";}
            public Analysis analyze(byte[] pdf,List<Map<String,Object>> candidates){throw new AssertionError("Prepare first");}
            public Callable<Analysis> prepare(byte[] pdf,List<Map<String,Object>> candidates,int first,int last) {
                int index=prepared.getAndIncrement();
                return ()->{entered.countDown();releases[index].acquire();var questions=new ArrayList<DetectedQuestion>();
                    for(int p=0;p<5;p++)for(int q=0;q<2;q++)questions.add(new DetectedQuestion(""+(index*10+p*2+q+1),"formula",List.of(new Region(first+p,0,0,1,1)),null,"",false));
                    return new Analysis(index!=3,questions);};
            }
        };
        try(var document=new PDDocument();var executor=Executors.newSingleThreadExecutor()) {
            for(int i=0;i<35;i++)document.addPage(new PDPage());
            var future=executor.submit(()->HomeworkPdfParallelAnalysis.analyze(document,ai,List.of(),()->true,n->{progress.add(n);completed.release();}));
            try {
                assertThat(entered.await(5,TimeUnit.SECONDS)).as("seven overlapping calls").isTrue();
                for(int i=6;i>=0;i--){releases[i].release();assertThat(completed.tryAcquire(5,TimeUnit.SECONDS)).isTrue();}
                var result=future.get(5,TimeUnit.SECONDS);
                assertThat(result.complete()).isFalse();assertThat(result.questions()).hasSize(70);
                assertThat(result.questions()).extracting(DetectedQuestion::number).containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1,70).mapToObj(Integer::toString).toList());
                for(int i=0;i<70;i++)assertThat(result.questions().get(i).regions().getFirst().page()).isEqualTo(i/2+1);
                assertThat(progress).containsExactly(5,10,15,20,25,30,35);
            } finally {for(var release:releases)release.release();future.cancel(true);}
        }
    }
    @Test void cancellation_before_preparation_sends_nothing() throws Exception {
        try(var document=new PDDocument()) {
            document.addPage(new PDPage());
            assertThatThrownBy(()->HomeworkPdfParallelAnalysis.analyze(document,null,List.of(),()->false,n->{})).isInstanceOf(CancellationException.class);
        }
    }
}
