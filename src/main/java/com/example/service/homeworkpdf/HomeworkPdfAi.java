package com.example.service.homeworkpdf;

import java.util.List;
import java.util.Map;
import java.util.Arrays;
import java.util.concurrent.Callable;

public interface HomeworkPdfAi {
    boolean ready();
    String model();
    PdfTypes.Analysis analyze(byte[] pdf, List<Map<String,Object>> candidates);
    default PdfTypes.Analysis analyze(byte[] pdf,List<Map<String,Object>> candidates,int firstPage,int lastPage) {
        return analyze(pdf,candidates);
    }
    /** Prepare on the PDF-owning thread; only the remote call runs concurrently. */
    default Callable<PdfTypes.Analysis> prepare(byte[] pdf,List<Map<String,Object>> candidates,int firstPage,int lastPage) {
        byte[] copy=pdf.clone();
        return ()->{try{return analyze(copy,candidates,firstPage,lastPage);}finally{Arrays.fill(copy,(byte)0);}};
    }
}
