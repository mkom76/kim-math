package com.example.service.printnotebook;

import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class NotebookLayoutTest {
    private byte[] sample(boolean duplicate) throws IOException {
        try (var doc=new PDDocument(); var out=new ByteArrayOutputStream()) {
            var font=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int page=1;page<=2;page++) {
                var p=new PDPage();
                doc.addPage(p);
                try (var cs=new PDPageContentStream(doc,p)) {
                    for (int n=1;n<=4;n++) {
                        int x=n<=2?48:320, y=n%2==1?640:350;
                        cs.beginText();
                        cs.setFont(font,12);
                        cs.newLineAtOffset(x,y);
                        cs.showText((duplicate && n==2?1:n)+(page==1?".":". [Answer] 3"));
                        cs.newLineAtOffset(0,-50);
                        cs.showText("Example content");
                        cs.endText();
                    }
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test void extractsNumberMasksAndBoundsWithoutConfusingAnswerList() throws Exception {
        var detector=new NotebookLayout();
        var bytes=sample(false);
        var data=detector.analyze(bytes,1);
        assertSame(data,detector.analyze(bytes,1));
        assertTrue(detector.analyze(bytes,2).question().isEmpty());
        var q=data.question().get("1");
        var s=data.solution().get("1");
        assertTrue(q.confident() && s.confident());
        assertEquals(1,q.bounds().page());
        assertEquals(2,s.bounds().page());
        assertTrue(s.printedNumber().width()<.03);
        assertFalse(data.solution().get("4").confident());
        var pair=new NotebookPdf.Pair("1",new NotebookPdf.Clip("1",q.bounds(),q.printedNumber(),true),
                new NotebookPdf.Clip("1",s.bounds(),s.printedNumber(),true));
        assertEquals(1,NotebookPdf.plan(List.of(pair),1,2).size());
    }

    @Test void ambiguousNumbersAndUnreadableFilesRemainManual() throws Exception {
        var detector=new NotebookLayout();
        var duplicate=detector.analyze(sample(true),1);
        assertFalse(duplicate.question().containsKey("1"));
        assertFalse(duplicate.solution().containsKey("1"));
        assertTrue(detector.analyze(new byte[0],1).solution().isEmpty());
    }
}
