package com.example.service.homeworkpdf;

import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.PDFRenderer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

/** Five owned pages plus one context page on either side. No unbounded PDF byte copies. */
public final class HomeworkPdfBatches {
    public static final int PAGES=5;
    private static final int MAX_BATCH_BYTES=8*1024*1024;
    private HomeworkPdfBatches() {}
    public record Batch(byte[] pdf,int offset,int firstPage,int lastPage,boolean optimized) {}
    public static Batch create(PDDocument source,int start) throws IOException {
        int end=Math.min(start+PAGES,source.getNumberOfPages());
        int from=Math.max(0,start-1),to=Math.min(source.getNumberOfPages(),end+1);
        try(var selected=new PDDocument();var out=new BoundedOutput()) {
            for(int i=from;i<to;i++)PdfPageSelection.copyPage(selected,source.getPage(i));
            selected.save(out);
            return new Batch(out.toByteArray(),from,start-from+1,end-from,false);
        } catch(BatchTooLarge e) {
            // Large image resources are rasterized one page at a time for the bounded AI request.
            try(var selected=new PDDocument();var out=new BoundedOutput()) {
                var renderer=new PDFRenderer(source);renderer.setSubsamplingAllowed(true);
                for(int i=from;i<to;i++) {
                    var box=source.getPage(i).getCropBox();
                    float dpi=Math.min(150,2000*72/Math.max(box.getWidth(),box.getHeight()));
                    var bitmap=renderer.renderImageWithDPI(i,dpi,org.apache.pdfbox.rendering.ImageType.RGB);
                    try {
                        var page=new PDPage(new org.apache.pdfbox.pdmodel.common.PDRectangle(bitmap.getWidth(),bitmap.getHeight()));
                        selected.addPage(page);
                        try(var content=new PDPageContentStream(selected,page)) {
                            content.drawImage(JPEGFactory.createFromImage(selected,bitmap,0.85f),0,0,bitmap.getWidth(),bitmap.getHeight());
                        }
                    } finally {bitmap.flush();}
                }
                selected.save(out);
                return new Batch(out.toByteArray(),from,start-from+1,end-from,true);
            }
        }
    }
    public static List<PdfTypes.DetectedQuestion> owned(PdfTypes.Analysis result,Batch batch,int totalPages) {
        if(result==null||result.questions()==null||result.questions().size()>HomeworkPdfFiles.MAX_QUESTIONS)
            throw new IllegalArgumentException("Invalid batch result");
        var owned=new ArrayList<PdfTypes.DetectedQuestion>();
        int batchPages=Math.min(totalPages-batch.offset(),batch.lastPage()+1);
        for(var question:result.questions()) {
            if(question==null)throw new IllegalArgumentException("Invalid batch question");
            HomeworkPdfService.validateRegions(question.regions(),batchPages);
            int first=question.regions().stream().mapToInt(PdfTypes.Region::page).min().orElseThrow();
            if(first<batch.firstPage()||first>batch.lastPage())continue;
            var regions=question.regions().stream().map(r->new PdfTypes.Region(r.page()+batch.offset(),r.x(),r.y(),r.width(),r.height())).toList();
            String reason=batch.optimized()?"큰 페이지 이미지를 최적화했습니다. 원본과 수식을 확인해 주세요. "+Objects.toString(question.reason(),""):question.reason();
            owned.add(new PdfTypes.DetectedQuestion(question.number(),question.text(),regions,question.typeId(),reason,question.needsReview()||batch.optimized()));
        }
        return owned;
    }
    private static final class BatchTooLarge extends RuntimeException {}
    private static final class BoundedOutput extends ByteArrayOutputStream {
        @Override public synchronized void write(int value) {if(count>=MAX_BATCH_BYTES)throw new BatchTooLarge();super.write(value);}
        @Override public synchronized void write(byte[] bytes,int offset,int length) {
            if(length>MAX_BATCH_BYTES-count)throw new BatchTooLarge();super.write(bytes,offset,length);
        }
    }
}
