package com.example.service.printnotebook;

import com.example.service.homeworkpdf.ExamPdfTypes.Region;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.*;

/** Coordinates are fractions of the rotated, visible PDF page. No source PDF objects leave this renderer. */
public final class NotebookPdf {
    private NotebookPdf() {}

    public record Clip(String source, Region bounds, Region printedNumber, boolean reviewed, List<Region> continuations) {
        public Clip(String source, Region bounds, Region printedNumber, boolean reviewed) {
            this(source, bounds, printedNumber, reviewed, List.of());
        }
        public Clip {
            continuations = continuations == null ? List.of() : List.copyOf(continuations);
        }
    }
    public record Pair(String source, Clip question, Clip solution) {}
    public record Entry(int number, Pair pair) {}

    public static List<Entry> plan(List<Pair> pairs, int questionPages, int pages) {
        if (questionPages < 1 || questionPages >= pages || pairs.isEmpty())
            throw new IllegalArgumentException("문제와 해설 페이지를 확인해 주세요.");
        Set<String> used = new HashSet<>();
        Set<Region> regions = new HashSet<>();
        List<Entry> entries = new ArrayList<>();
        for (Pair pair : pairs) {
            if (pair == null || pair.source() == null || pair.source().isBlank()
                    || !used.add(pair.source().strip()))
                throw new IllegalArgumentException("원본 번호가 비었거나 중복되었습니다.");
            check(pair.source(), pair.question(), 1, questionPages, regions);
            check(pair.source(), pair.solution(), questionPages + 1, pages, regions);
            entries.add(new Entry(entries.size() + 1, pair));
        }
        return List.copyOf(entries);
    }

    private static boolean valid(Region r) {
        return r != null && r.page() > 0 && r.x() >= 0 && r.y() >= 0
                && r.width() > 0 && r.height() > 0
                && r.x() + r.width() <= 1.000001 && r.y() + r.height() <= 1.000001;
    }

    private static void check(String source, Clip clip, int first, int last, Set<Region> regions) {
        if (clip == null || !clip.reviewed() || !source.equals(clip.source()) || !valid(clip.bounds()))
            throw new IllegalArgumentException("같은 원본 번호의 문제와 해설을 확인해 주세요.");
        Region b = clip.bounds(), n = clip.printedNumber();
        if (b.page() < first || b.page() > last || !regions.add(b) || !valid(n)
                || n.page() != b.page() || n.x() < b.x() || n.y() < b.y()
                || n.x() + n.width() > b.x() + b.width() + 1e-9
                || n.y() + n.height() > b.y() + b.height() + 1e-9
                || n.width() > b.width() * .25 || n.height() > .06
                || n.x() > b.x() + .25 * b.width() || n.y() > b.y() + .25 * b.height()
                || !regions.add(n))
            throw new IllegalArgumentException("페이지와 원래 번호를 가릴 영역을 다시 확인해 주세요.");
        if (clip.continuations().size() > 5)
            throw new IllegalArgumentException("문제와 해설은 각각 최대 6개 영역까지 연결할 수 있습니다.");
        for (var part : clip.continuations()) {
            if (!valid(part) || part.page() < first || part.page() > last || !regions.add(part))
                throw new IllegalArgumentException("이어지는 영역의 페이지와 중복을 확인해 주세요.");
        }
    }

    public static BufferedImage page(PDDocument doc, int page) throws IOException {
        if (doc.isEncrypted() || page < 1 || page > doc.getNumberOfPages())
            throw new IOException("Invalid notebook page");
        var box = doc.getPage(page - 1).getCropBox();
        float edge = Math.max(box.getWidth(), box.getHeight());
        if (!Float.isFinite(edge) || !(Math.min(box.getWidth(), box.getHeight()) >= 1))
            throw new IOException("Invalid page size");
        var renderer = new PDFRenderer(doc);
        renderer.setSubsamplingAllowed(true);
        return renderer.renderImage(page - 1, Math.min(3f, 2600f / edge));
    }

    private record Tile(byte[] png, int margin, double unitsPerPixel) {}
    public record Images(String source, int number, byte[] question, byte[] solution,
                         int questionMargin, int solutionMargin, double solutionUnitsPerPixel,
                         String title, List<String> typePath) {
        Images withLayout(String title, List<String> typePath) {
            return new Images(source,number,question,solution,questionMargin,solutionMargin,solutionUnitsPerPixel,title,typePath);
        }
    }

    public static void render(PDDocument doc, int questionPages, List<Pair> pairs,
                              java.util.function.Consumer<Images> output) throws IOException {
        var entries = plan(pairs, questionPages, doc.getNumberOfPages());
        for (Entry entry : entries) {
            var pair = entry.pair();
            output.accept(images(doc,pair,entry.number()));
        }
    }

    static Images renderPair(PDDocument doc, int questionPages, Pair pair, int number) throws IOException {
        plan(List.of(pair),questionPages,doc.getNumberOfPages());
        return images(doc,pair,number);
    }

    private static Images images(PDDocument doc, Pair pair, int number) throws IOException {
        var q = extract(doc,pair.question(),number);
        var s = extract(doc,pair.solution(),number);
        return new Images(pair.source(),number,q.png(),s.png(),q.margin(),s.margin(),s.unitsPerPixel(),"",List.of());
    }

    private static Tile extract(PDDocument doc, Clip clip, int number) throws IOException {
        var bitmap = page(doc, clip.bounds().page());
        var page = doc.getPage(clip.bounds().page()-1);
        var box = page.getCropBox();
        // HWPX uses 100 units per PDF point. Preserve physical size after stitching.
        double units = 100d * page.getUserUnit() * Math.max(box.getWidth(),box.getHeight())
                / Math.max(bitmap.getWidth(),bitmap.getHeight());
        try {
            int size = Math.clamp(Math.round(bitmap.getWidth() * .034f), 20, 60);
            int margin = size * 3;
            var first = numbered(bitmap, clip, number, size, margin);
            if (clip.continuations().isEmpty()) return encode(first,margin,units);
            var parts = new ArrayList<BufferedImage>();
            parts.add(first);
            int width = first.getWidth(), height = first.getHeight();
            for (var r : clip.continuations()) {
                boolean reuse = r.page() == clip.bounds().page();
                var src = reuse ? bitmap : page(doc, r.page());
                try {
                    int w = src.getWidth(), h = src.getHeight();
                    int x = (int)(r.x()*w), y = (int)(r.y()*h);
                    int cw = Math.min(w,(int)Math.ceil((r.x()+r.width())*w))-x;
                    int ch = Math.min(h,(int)Math.ceil((r.y()+r.height())*h))-y;
                    if (cw < 32 || ch < 12) throw new IllegalArgumentException("이어지는 영역이 너무 작습니다.");
                    width = Math.max(width, margin + cw);
                    height += 12 + ch;
                    if ((long)width*height > 16_000_000)
                        throw new IllegalArgumentException("연결한 영역이 너무 큽니다.");
                    var piece = new BufferedImage(cw,ch,BufferedImage.TYPE_INT_RGB);
                    var g = piece.createGraphics();
                    try { g.drawImage(src,0,0,cw,ch,x,y,x+cw,y+ch,null); }
                    finally { g.dispose(); }
                    parts.add(piece);
                } finally { if (!reuse) src.flush(); }
            }
            // Keep the installed worker's PNG limits and its removable number gutter.
            double scale = Math.min(1d,2700d/height);
            int gutter = (int)Math.round(margin*scale);
            var combined = new BufferedImage((int)Math.ceil(width*scale),Math.min(2700,(int)Math.ceil(height*scale)),
                    BufferedImage.TYPE_INT_RGB);
            var g = combined.createGraphics();
            try {
                g.setColor(Color.WHITE);
                g.fillRect(0,0,width,height);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                int top = 0;
                for (var part : parts) {
                    int left = part == first ? 0 : gutter;
                    g.drawImage(part,left,(int)Math.round(top*scale),(int)Math.round(part.getWidth()*scale),
                            (int)Math.round(part.getHeight()*scale),null);
                    top += part.getHeight()+12;
                }
            } finally { g.dispose(); }
            return encode(combined,gutter,units/scale);
        } finally {
            bitmap.flush();
        }
    }

    private static BufferedImage numbered(BufferedImage page, Clip clip, int number, int size, int margin) throws IOException {
        if (number < 1 || number > 999) throw new IllegalArgumentException("Invalid number");
        check(clip.source(), clip, 1, Integer.MAX_VALUE, new HashSet<>());
        Region b = clip.bounds(), n = clip.printedNumber();
        int w = page.getWidth(), h = page.getHeight();
        int x = (int)Math.floor(b.x()*w), y = (int)Math.floor(b.y()*h);
        int right = Math.min(w, (int)Math.ceil((b.x()+b.width())*w));
        int bottom = Math.min(h, (int)Math.ceil((b.y()+b.height())*h));
        int leftMask = (int)Math.floor(n.x()*w), topMask = (int)Math.floor(n.y()*h);
        int rightMask = (int)Math.ceil((n.x()+n.width())*w);
        int bottomMask = (int)Math.ceil((n.y()+n.height())*h);
        if (rightMask-leftMask < 2 || bottomMask-topMask < 2 || right-x < 32 || bottom-y < 12)
            throw new IllegalArgumentException("선택 영역이 너무 작습니다.");

        var image = new BufferedImage(margin + right-x, Math.max(bottom-y, size*2), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            g.drawImage(page, margin, 0, image.getWidth(), bottom-y, x, y, right, bottom, null);
            g.fillRect(margin + leftMask-x, topMask-y, rightMask-leftMask, bottomMask-topMask);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, size));
            g.setColor(new Color(24, 56, 95));
            String label = number + ".";
            var metrics = g.getFontMetrics();
            int labelX = margin - metrics.stringWidth(label) - 4;
            int labelY = (topMask+bottomMask)/2-y + (metrics.getAscent()-metrics.getDescent())/2;
            g.drawString(label, Math.max(0, labelX), Math.clamp(labelY, metrics.getAscent(), image.getHeight()-metrics.getDescent()));
        } finally {
            g.dispose();
        }
        return image;
    }

    private static Tile encode(BufferedImage image, int margin, double units) throws IOException {
        var bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", bytes)) throw new IOException("PNG unavailable");
        return new Tile(bytes.toByteArray(),margin,units);
    }
}
