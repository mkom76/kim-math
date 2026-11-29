package com.example.service.homeworkpdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.example.service.homeworkpdf.PdfTypes.*;

class HomeworkPdfBatchesTest {
    @Test void oversized_shared_resources_use_bounded_page_images_and_require_review() throws Exception {
        try(var source=new PDDocument()) {
            var resources=new PDResources();
            var data=source.getDocument().createCOSStream();
            var bytes=new byte[9*1024*1024];new Random(42).nextBytes(bytes);
            try(var stream=data.createOutputStream()){stream.write(bytes);}
            resources.getCOSObject().setItem(org.apache.pdfbox.cos.COSName.getPDFName("UnusedData"),data);
            for(int i=0;i<6;i++){var page=new PDPage();page.setResources(resources);source.addPage(page);}
            var batch=HomeworkPdfBatches.create(source,0);
            assertThat(batch.optimized()).isTrue();assertThat(batch.pdf().length).isLessThanOrEqualTo(8*1024*1024);
            var question=HomeworkPdfBatches.owned(new Analysis(true,List.of(question("1",1))),batch,6).getFirst();
            assertThat(question.needsReview()).isTrue();assertThat(question.reason()).contains("최적화");
        }
    }
    @Test void context_pages_are_excluded_and_cross_page_regions_keep_original_page_numbers() throws Exception {
        try(var source=new PDDocument()) {
            for(int i=0;i<12;i++)source.addPage(new PDPage());
            var batch=HomeworkPdfBatches.create(source,5);
            try(var split=Loader.loadPDF(batch.pdf())) {assertThat(split.getNumberOfPages()).isEqualTo(7);}
            assertThat(batch.offset()).isEqualTo(4);
            var result=new Analysis(true,List.of(question("previous",1,2),question("6",2),question("10",6,7),question("next",7)));
            var owned=HomeworkPdfBatches.owned(result,batch,12);
            assertThat(owned).extracting(DetectedQuestion::number).containsExactly("6","10");
            assertThat(owned.getLast().regions()).extracting(Region::page).containsExactly(10,11);
            assertThat(HomeworkPdfBatches.owned(new Analysis(true,List.of()),batch,12)).isEmpty();
            assertThatThrownBy(()->HomeworkPdfBatches.owned(new Analysis(true,List.of(question("invalid",8))),batch,12))
                    .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        }
    }
    private static DetectedQuestion question(String number,int... pages) {
        return new DetectedQuestion(number,"내용",Arrays.stream(pages).mapToObj(page->new Region(page,0,0,1,1)).toList(),null,"",false);
    }
}
