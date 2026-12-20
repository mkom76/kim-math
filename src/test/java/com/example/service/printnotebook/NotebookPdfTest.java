package com.example.service.printnotebook;

import com.example.service.homeworkpdf.ExamPdfTypes.Region;
import com.example.service.printnotebook.NotebookPdf.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class NotebookPdfTest {
    static Clip clip(String source, int page, int row) {
        double y = row * .25;
        return new Clip(source, new Region(page,0,y,1,.2), new Region(page,.02,y+.01,.09,.05), true);
    }

    static Pair pair(String source, int row) {
        return new Pair(source, clip(source,1,row), clip(source,2,row));
    }

    @Test void readsOldSingleRegionJsonWithoutMigration() throws Exception {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var original=clip("2",1,0);
        var json=mapper.valueToTree(original);
        ((com.fasterxml.jackson.databind.node.ObjectNode)json).remove("continuations");
        assertEquals(original,mapper.treeToValue(json,Clip.class));
    }

    @Test void stitchesBothSidesInOrderAndRespectsPageSplit() throws Exception {
        var q=clip("2",1,0);
        var a=clip("2",3,0);
        var tail=new Region(2,0,0,1,1);
        var question=new Clip("2",q.bounds(),q.printedNumber(),true,List.of(tail));
        var solution=new Clip("2",a.bounds(),a.printedNumber(),true,List.of(new Region(3,0,.3,1,.2)));
        var pair=new Pair("2",question,solution);
        try(var doc=new PDDocument()) {
            for(int i=0;i<3;i++) doc.addPage(new PDPage(new PDRectangle(600,900)));
            try(var stream=new PDPageContentStream(doc,doc.getPage(1))) {
                stream.setNonStrokingColor(java.awt.Color.BLUE);
                stream.addRect(0,0,600,900);
                stream.fill();
            }
            var images=NotebookPdf.renderPair(doc,2,pair,1);
            var img=ImageIO.read(new ByteArrayInputStream(images.question()));
            assertEquals(2700,img.getHeight());
            assertEquals(90000d/2600,images.solutionUnitsPerPixel(),0.01);
            assertEquals(images.solutionUnitsPerPixel(),images.withLayout("title",List.of()).solutionUnitsPerPixel());
            assertEquals(java.awt.Color.BLUE.getRGB(),img.getRGB(images.questionMargin()+10,2500));
            assertEquals(java.awt.Color.WHITE.getRGB(),img.getRGB(4,2500));
            assertTrue(ImageIO.read(new ByteArrayInputStream(images.solution())).getHeight()>1000);
        }
        for(var bad:List.of(List.of(tail,tail),List.of(q.bounds()),List.of(a.bounds()),Collections.nCopies(6,tail))) {
            var invalid=new Clip("2",q.bounds(),q.printedNumber(),true,bad);
            assertThrows(IllegalArgumentException.class,()->NotebookPdf.plan(List.of(new Pair("2",invalid,solution)),2,3));
        }
    }

    @Test void matchedNumbersAndUnchangedContent() throws Exception {
        var pairs = List.of(pair("3",0), pair("7",1), pair("15",2));
        try (var doc = new PDDocument()) {
            var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int side = 0; side < 2; side++) {
                var page = new PDPage(new PDRectangle(400,600));
                doc.addPage(page);
                try (var stream = new PDPageContentStream(doc,page)) {
                    int y = 574;
                    for (var pair : pairs) {
                        stream.beginText();
                        stream.setFont(font,14);
                        stream.newLineAtOffset(12,y);
                        stream.showText(pair.source()+".");
                        stream.newLineAtOffset(42,0);
                        stream.showText(side == 0 ? "Solve 2x + "+pair.source()+" = 21.    [4 pts]"
                                : "x = (21 - "+pair.source()+") / 2");
                        stream.endText();
                        y -= 150;
                    }
                }
            }
            var results = new ArrayList<Images>();
            NotebookPdf.render(doc,1,pairs,results::add);
            assertEquals(List.of("3","7","15"),results.stream().map(Images::source).toList());
            assertEquals(List.of(1,2,3),results.stream().map(Images::number).toList());
            var margins = new ArrayList<Integer>();
            for (int side = 1; side <= 2; side++) {
                var original = NotebookPdf.page(doc,side);
                for (var result : results) {
                    byte[] bytes = side == 1 ? result.question() : result.solution();
                    var img = ImageIO.read(new ByteArrayInputStream(bytes));
                    int offset = img.getWidth()-original.getWidth();
                    int top = (result.number()-1)*450;
                    int hash = Arrays.hashCode(img.getRGB(0,0,offset,180,null,0,offset));
                    if (side == 1) { assertFalse(margins.contains(hash)); margins.add(hash); }
                    else assertEquals(margins.get(result.number()-1),hash);
                    assertArrayEquals(original.getRGB(150,top,1050,180,null,0,1050),
                            img.getRGB(offset+150,0,1050,180,null,0,1050));
                    assertTrue(Arrays.stream(img.getRGB(offset,0,140,180,null,0,140)).allMatch(p -> p == -1));
                }
            }
        }
    }

    @Test void rejectsAmbiguousPairsBeforeRendering() {
        var first = pair("3",0);
        var unreviewed = new Clip("3",first.solution().bounds(),first.solution().printedNumber(),false);
        for (var bad : Arrays.asList(null,clip("7",2,0),clip("3",1,0),unreviewed,
                new Clip("3",first.solution().bounds(),new Region(2,0,0,.6,.2),true),
                new Clip("3",first.solution().bounds(),new Region(2,Double.NaN,0,.04,.02),true))) {
            assertThrows(IllegalArgumentException.class, () -> NotebookPdf.plan(
                    List.of(new Pair("3",first.question(),bad)),1,2));
        }
        assertThrows(IllegalArgumentException.class, () -> NotebookPdf.plan(List.of(first,first),1,2));
        assertThrows(IllegalArgumentException.class, () -> NotebookPdf.plan(List.of(first,pair("7",0)),1,2));
    }
}
