package com.example.service.printnotebook;

import com.example.service.homeworkpdf.ExamPdfTypes.Region;
import com.example.service.homeworkpdf.HomeworkPdfFiles;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

/** Only geometry is cached. Unknown layouts continue through the manual editor. */
@Component
public class NotebookLayout {
    public record Area(Region bounds, Region printedNumber, boolean confident, List<Region> continuations) {
        public Area(Region bounds, Region printedNumber, boolean confident) {
            this(bounds, printedNumber, confident, List.of());
        }
    }
    public record Layout(Map<String,Area> question, Map<String,Area> solution) {}
    private static final Layout EMPTY = new Layout(Map.of(), Map.of());
    private final Map<String,Layout> cache = new LinkedHashMap<>(32,.75f,true);

    public Layout analyze(byte[] bytes, int split) {
        String key = HomeworkPdfFiles.hash(bytes) + ":" + split;
        synchronized (cache) {
            var hit = cache.get(key);
            if (hit != null) return hit;
        }
        Layout layout;
        try (var doc = Loader.loadPDF(bytes)) {
            if (doc.isEncrypted() || split < 1 || split >= doc.getNumberOfPages()
                    || doc.getNumberOfPages() > HomeworkPdfFiles.EXAM_MAX_PAGES) return EMPTY;
            var reader = new Reader(split);
            reader.setSortByPosition(true);
            reader.writeText(doc, java.io.Writer.nullWriter());
            layout = reader.layout(doc);
        } catch (IOException | RuntimeException unavailable) {
            layout = EMPTY;
        }
        synchronized (cache) {
            if (cache.size() >= 64) cache.remove(cache.keySet().iterator().next());
            cache.put(key,layout);
        }
        return layout;
    }

    private record Anchor(int page, int number, double x, double baseline, double end, double size) {
        int column() { return x < .4 ? 0 : 1; }
    }

    private static final class Reader extends PDFTextStripper {
        private static final Pattern NUMBER = Pattern.compile("^([1-9][0-9]{0,2})[.)](?![0-9])");
        private static final Pattern ANSWER = Pattern.compile("^([1-9][0-9]{0,2})[.)]\\s*\\[\\s*(?:정답|Answer)\\s*]");
        private final int split;
        private record Stop(int page, double x, double y) {}
        private final List<Stop> stops = new ArrayList<>();
        private final List<Anchor> markers = new ArrayList<>();
        private int count;
        Reader(int split) { this.split = split; }

        @Override protected void writeString(String text, List<TextPosition> glyphs) throws IOException {
            count += glyphs.size();
            if (count > 160000 || markers.size() > 180) throw new IOException("Layout limit");
            int page = getCurrentPageNo();
            if (page<=split && !glyphs.isEmpty() && (text.contains("[서답형") || text.contains("배점"))) {
                var p = glyphs.getFirst();
                stops.add(new Stop(page,p.getX()/p.getPageWidth(),p.getY()/p.getPageHeight()-.026));
            }
            var match = (page <= split ? NUMBER : ANSWER).matcher(text);
            if (!match.find() || glyphs.size() <= match.end(1)) return;
            var first = glyphs.getFirst();
            var dot = glyphs.get(match.end(1));
            if (first.getRotation()!=0 || !".)".contains(dot.getUnicode())) return;
            double x = first.getX()/first.getPageWidth();
            double y = first.getY()/first.getPageHeight();
            double end = (dot.getX()+dot.getWidth())/first.getPageWidth();
            double size = first.getFontSizeInPt()/first.getPageHeight();
            if (x < .025 || (x > .18 && x < .5) || x > .63 || y < .045 || y > .92
                    || end <= x || end-x > .065 || size < .007 || size > .034) return;
            markers.add(new Anchor(page,Integer.parseInt(match.group(1)),x,y,end,size));
        }

        Layout layout(PDDocument doc) throws IOException {
            markers.sort(Comparator.comparingInt(Anchor::page).thenComparingInt(Anchor::column)
                    .thenComparingDouble(Anchor::baseline));
            var renderer = new PDFRenderer(doc);
            renderer.setSubsamplingAllowed(true);
            return new Layout(side(doc,renderer,true),side(doc,renderer,false));
        }

        private Map<String,Area> side(PDDocument doc, PDFRenderer renderer, boolean question) throws IOException {
            var list = markers.stream().filter(m -> (m.page <= split)==question).toList();
            if (list.isEmpty()) return Map.of();
            boolean two = list.stream().anyMatch(m -> m.column()==1);
            var out = new HashMap<String,Area>();
            int page = 0;
            BufferedImage image = null;
            for (int i=0;i<list.size();i++) {
                Anchor a = list.get(i);
                if (list.stream().filter(m->m.number==a.number).count()!=1) continue;
                if (page!=a.page) {
                    if (image!=null) image.flush();
                    page = a.page;
                    var box = doc.getPage(page-1).getCropBox();
                    if (box.getHeight()<100 || box.getWidth()<100 || box.getWidth()>box.getHeight()) return Map.of();
                    image = renderer.renderImage(page-1,1200f/box.getHeight());
                }
                Anchor next = i+1<list.size()?list.get(i+1):null;
                boolean same = next!=null && next.page==page && next.column()==a.column();
                boolean ordered = (i==0 ? a.number==1 : list.get(i-1).number+1==a.number)
                        && (next==null || next.number==a.number+1);
                // End-of-column answers may resume on the next page or in the opposite column.
                boolean ends = same || (next!=null && next.baseline<.205
                        && next.page*2+next.column()==page*2+a.column()+1);
                double limit = same ? next.baseline-next.size*1.18 : .91;
                for (Stop stop : stops) {
                    if (stop.page==a.page && Math.abs(stop.x-a.x)<.05 && stop.y>a.baseline+.04)
                        limit=Math.min(limit,stop.y);
                }
                boolean aligned = Math.abs(a.x-(a.column()==0 ? .078 : .523)) < .009;
                var area = crop(image,a,limit,two,ordered && ends && two && aligned);
                // A new column can contain the previous answer above the next anchor.
                if (area!=null && !same && ordered && two && aligned && next!=null
                        && next.page*2+next.column()==page*2+a.column()+1 && next.baseline>.205) {
                    var nextBox = doc.getPage(next.page-1).getCropBox();
                    if (nextBox.getHeight()<100 || nextBox.getWidth()<100 || nextBox.getWidth()>nextBox.getHeight())
                        return Map.of();
                    var other = next.page==page ? image : renderer.renderImage(next.page-1,1200f/nextBox.getHeight());
                    try {
                        var tail = continuation(other,next);
                        if (tail!=null) area = new Area(area.bounds(),area.printedNumber(),false,List.of(tail));
                    } finally { if (other!=image) other.flush(); }
                }
                if (area!=null) out.put(Integer.toString(a.number),area);
            }
            if (image!=null) image.flush();
            return Map.copyOf(out);
        }
    }

    private static Region continuation(BufferedImage image, Anchor next) {
        int w=image.getWidth(), h=image.getHeight();
        double x=next.x-.005, right=next.column()==0 ? .497 : .929;
        if (x<0 || right-x<.28) return null;
        int left=(int)(x*w), end=(int)(right*w);
        int top=(int)(.174*h), bottom=(int)((next.baseline-next.size*1.18)*h);
        while (top<bottom && blank(image,top,left,end)) top++;
        while (bottom>top && blank(image,bottom,left,end)) bottom--;
        if (bottom-top<.012*h) return null;
        return new Region(next.page,x,(top-4d)/h,right-x,(bottom-top+8d)/h);
    }

    private static Area crop(BufferedImage image, Anchor a, double limit, boolean two, boolean confident) {
        double x = a.x-.005, top = a.baseline-a.size*.94;
        double right = two && a.column()==0 ? .497 : Math.min(.977,a.x+(two ? .406 : .858));
        if (limit-top<.04 || right-x<.27) return null;
        int w=image.getWidth(), h=image.getHeight();
        int y=(int)(limit*h), last=y;
        while (last>top*h && blank(image,last,(int)(x*w),(int)(right*w))) last--;
        if ((double)last/h-top<.031) return null;
        double bottom=Math.min(limit,(last+5d)/h);
        var bounds=new Region(a.page,x,top,right-x,bottom-top);
        var mask=new Region(a.page,a.x-.0025,top+.0005,a.end-a.x+.005,a.size*1.12);
        // Never auto-accept a crop that touches the following line or cuts through ink.
        boolean clear = y-last>=5 && a.size*1.12<=.06 && mask.width()<=bounds.width()*.25
                && blank(image,(int)(top*h),(int)(x*w),(int)(right*w));
        return new Area(bounds,mask,confident && clear);
    }

    private static boolean blank(BufferedImage img,int y,int left,int right) {
        for(int x=left;x<right;x++) if((img.getRGB(x,y)&255)<175) return false;
        return true;
    }
}
