package com.example.service.homeworkpdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;

/** Explicit visual input preserves the layout of fractions, braces and piecewise conditions. */
final class PdfPageImages {
    static final int MAX_PAGE_BYTES=768*1024;
    record Pages(int count,List<Map<String,Object>> content) {}
    private PdfPageImages() {}

    static Pages render(byte[] pdf) throws IOException {
        try(var document=Loader.loadPDF(pdf)) {
            int count=document.getNumberOfPages();
            if(document.isEncrypted()||count<1||count>HomeworkPdfBatches.PAGES+2)throw new IOException("Invalid analysis page count");
            var renderer=new PDFRenderer(document);renderer.setSubsamplingAllowed(true);
            var content=new ArrayList<Map<String,Object>>();
            for(int page=0;page<count;page++) {
                byte[] jpeg=null;
                for(int edge:new int[]{2000,1400,1000}) {
                    var box=document.getPage(page).getCropBox();
                    float dpi=Math.min(150,edge*72f/Math.max(box.getWidth(),box.getHeight()));
                    var bitmap=renderer.renderImageWithDPI(page,dpi,ImageType.RGB);
                    try(var out=new ByteArrayOutputStream()) {
                        if(!ImageIO.write(bitmap,"jpeg",out))throw new IOException("JPEG encoder unavailable");
                        if(out.size()<=MAX_PAGE_BYTES){jpeg=out.toByteArray();break;}
                    } finally {bitmap.flush();}
                }
                if(jpeg==null)throw new IOException("Page exceeds bounded visual input size");
                content.add(Map.of("type","input_text","text","PDF 페이지 "+(page+1)+" (이 이미지의 페이지 번호이며 인쇄된 쪽수와 다를 수 있습니다.)"));
                content.add(Map.of("type","input_image","image_url","data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(jpeg),"detail","high"));
                Arrays.fill(jpeg,(byte)0);
            }
            return new Pages(count,List.copyOf(content));
        }
    }
}
