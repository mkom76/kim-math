package com.example.service.homeworkpdf;

import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;
import javax.imageio.ImageIO;
import java.io.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class PdfPageImagesTest {
    @Test void renders_branch_rows_as_visible_bounded_images_in_physical_page_order() throws Exception {
        try(var document=new PDDocument();var output=new ByteArrayOutputStream()) {
            for(int i=0;i<2;i++) {
                var page=new PDPage();document.addPage(page);
                try(var content=new PDPageContentStream(document,page)) {
                    content.beginText();content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),18);
                    content.newLineAtOffset(60,650);content.showText("f(x) = { x+a, 3 <= x < b");
                    content.newLineAtOffset(0,-40);content.showText("       { cx+1, x >= b");content.endText();
                }
            }
            document.save(output);var rendered=PdfPageImages.render(output.toByteArray());
            assertThat(rendered.count()).isEqualTo(2);assertThat(rendered.content()).hasSize(4);
            for(int i=0;i<2;i++) {
                assertThat(rendered.content().get(i*2).get("text")).asString().contains("PDF 페이지 "+(i+1));
                String url=(String)rendered.content().get(i*2+1).get("image_url");
                byte[] jpeg=Base64.getDecoder().decode(url.substring(url.indexOf(',')+1));
                assertThat(jpeg.length).isLessThanOrEqualTo(768*1024);
                var image=ImageIO.read(new ByteArrayInputStream(jpeg));
                assertThat(Math.max(image.getWidth(),image.getHeight())).isBetween(1000,2000);
                long dark=0;
                for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++)if((image.getRGB(x,y)&0xffffff)<0x808080)dark++;
                assertThat(dark).isGreaterThan(500);
            }
        }
    }
    @Test void rejects_more_than_one_bounded_batch_before_rendering() throws Exception {
        try(var document=new PDDocument();var output=new ByteArrayOutputStream()) {
            for(int i=0;i<8;i++)document.addPage(new PDPage());document.save(output);
            assertThatThrownBy(()->PdfPageImages.render(output.toByteArray())).isInstanceOf(IOException.class);
        }
    }
}
