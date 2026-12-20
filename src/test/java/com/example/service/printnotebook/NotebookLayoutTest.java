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

    @Test void capturesShortTailsAndUnnumberedColumnsInsidePrintedFrame() throws Exception {
        try (var doc=new PDDocument(); var bytes=new ByteArrayOutputStream()) {
            var font=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for(int i=0;i<3;i++) {
                var page=new PDPage();
                doc.addPage(page);
                try(var cs=new PDPageContentStream(doc,page)) {
                    cs.addRect(40,65,530,601);
                    cs.stroke();
                    if (i==1) {
                        cs.beginText();
                        cs.setFont(font,10);
                        cs.newLineAtOffset(48,635);
                        cs.showText("1. [Answer] 2");
                        cs.newLineAtOffset(272,0);
                        cs.showText("2. [Answer] 3");
                        cs.endText();
                        cs.addRect(60,67,140,8);
                        cs.addRect(350,656,75,7);
                        cs.addRect(350,80,110,9);
                    } else if (i==2) {
                        cs.addRect(52,655,80,7);
                        cs.addRect(58,505,120,6);
                    }
                    cs.addRect(65,30,150,10);
                    cs.fill();
                }
            }
            doc.save(bytes);
            var answers=new NotebookLayout().analyze(bytes.toByteArray(),1).solution();
            var first=answers.get("1");
            var end=first.bounds().y()+first.bounds().height();
            assertTrue(end>.915 && end<.918);
            var tail=first.continuations().getFirst();
            assertTrue(tail.y()>.159 && tail.y()<.163);
            assertTrue(tail.y()+tail.height()<.19);
            assertFalse(first.confident());
            var last=answers.get("2").continuations();
            assertEquals(1,last.size());
            assertEquals(3,last.getFirst().page());
        }
    }

    @Test void usesPrintedDividerEvenWithoutAnyRightHandNumber() throws Exception {
        try (var doc=new PDDocument(); var bytes=new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            var page=new PDPage();
            doc.addPage(page);
            try(var cs=new PDPageContentStream(doc,page)) {
                cs.addRect(305,70,1,590);
                cs.addRect(350,617,95,26);
                cs.addRect(146,645,12,13);
                cs.addRect(50,540,68,18);
                cs.fill();
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),10);
                cs.newLineAtOffset(48,640);
                cs.showText("1. [Answer] 3");
                cs.endText();
            }
            doc.save(bytes);
            var solution=new NotebookLayout().analyze(bytes.toByteArray(),1).solution().get("1");
            assertTrue(solution.bounds().y()<(792-658)/792d);
            assertTrue(solution.printedNumber().y()>solution.bounds().y());
            assertEquals(1,solution.continuations().size());
            assertTrue(solution.continuations().getFirst().x()>.5);
        }
    }

    @Test void ambiguousNumbersAndUnreadableFilesRemainManual() throws Exception {
        var detector=new NotebookLayout();
        var duplicate=detector.analyze(sample(true),1);
        assertFalse(duplicate.question().containsKey("1"));
        assertFalse(duplicate.solution().containsKey("1"));
        assertTrue(detector.analyze(new byte[0],1).solution().isEmpty());
    }
}
