package com.example.service.homeworkpdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** PDFBox and image preparation stay on one thread; at most seven remote calls are in flight. */
final class HomeworkPdfParallelAnalysis {
    static final int CONCURRENCY=7;
    private record Part(int start,HomeworkPdfBatches.Batch batch,PdfTypes.Analysis analysis) {}
    private HomeworkPdfParallelAnalysis() {}

    static PdfTypes.Analysis analyze(PDDocument document,HomeworkPdfAi ai,List<Map<String,Object>> candidates,
                                     BooleanSupplier active,IntConsumer progress) throws Exception {
        int pages=document.getNumberOfPages(),next=0,running=0,done=0,count=0;
        boolean complete=true;
        var ordered=new TreeMap<Integer,List<PdfTypes.DetectedQuestion>>();
        var futures=new ArrayList<Future<Part>>();
        var executor=Executors.newFixedThreadPool(CONCURRENCY,r->{var t=new Thread(r,"homework-pdf-request");t.setDaemon(true);return t;});
        var completion=new ExecutorCompletionService<Part>(executor);
        try {
            while(next<pages||running>0) {
                if(Thread.currentThread().isInterrupted()||!active.getAsBoolean())throw new CancellationException();
                while(next<pages&&running<CONCURRENCY) {
                    if(Thread.currentThread().isInterrupted()||!active.getAsBoolean())throw new CancellationException();
                    int start=next;
                    var batch=HomeworkPdfBatches.create(document,start);
                    try {
                        var call=ai.prepare(batch.pdf(),candidates,batch.firstPage(),batch.lastPage());
                        if(Thread.currentThread().isInterrupted()||!active.getAsBoolean())throw new CancellationException();
                        var metadata=new HomeworkPdfBatches.Batch(new byte[0],batch.offset(),batch.firstPage(),batch.lastPage(),batch.optimized());
                        futures.add(completion.submit(()->new Part(start,metadata,call.call())));
                    } finally {Arrays.fill(batch.pdf(),(byte)0);}
                    next+=HomeworkPdfBatches.PAGES;running++;
                }
                var future=completion.poll(5,TimeUnit.SECONDS);
                if(future==null)continue;
                var part=future.get();running--;
                var owned=HomeworkPdfBatches.owned(part.analysis(),part.batch(),pages);
                count+=owned.size();
                if(count>HomeworkPdfFiles.MAX_QUESTIONS)throw new IllegalArgumentException("Question limit exceeded");
                ordered.put(part.start(),owned);complete &= part.analysis().complete();
                done+=Math.min(HomeworkPdfBatches.PAGES,pages-part.start());progress.accept(done);
            }
            return new PdfTypes.Analysis(complete,ordered.values().stream().flatMap(List::stream).toList());
        } finally {
            futures.forEach(f->f.cancel(true));executor.shutdownNow();
        }
    }
}
