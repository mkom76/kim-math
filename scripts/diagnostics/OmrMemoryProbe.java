package com.example.service.omr;

import com.example.entity.QuestionType;
import com.example.entity.TestQuestion;
import com.example.repository.TestQuestionRepository;
import com.example.repository.TestRepository;
import com.example.service.AuthorizationService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.image.BufferedImage;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;

/** Local synthetic data only. Runs the actual service without starting Spring or using a DB. */
public class OmrMemoryProbe {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("generate")) {
            try (var template = Loader.loadPDF(Path.of(args[1]).toFile()); var document = new PDDocument()) {
                var image = new PDFRenderer(template).renderImageWithDPI(0, 200);
                var size = template.getPage(0).getCropBox();
                for (int i = 0; i < OmrService.MAX_PAGES; i++) {
                    var page = new PDPage(size);
                    document.addPage(page);
                    // Separate image objects reproduce one scan per page, rather than a shared logo.
                    var scan = JPEGFactory.createFromImage(document, image, .75f, 200);
                    try (var content = new PDPageContentStream(document, page)) {
                        content.drawImage(scan, 0, 0, size.getWidth(), size.getHeight());
                    }
                }
                document.save(args[2]);
                image.flush();
            }
            System.out.println("synthetic_pdf_bytes=" + Files.size(Path.of(args[2])));
            return;
        }
        var tests = mock(TestRepository.class);
        var questions = mock(TestQuestionRepository.class);
        when(tests.findById(1L)).thenReturn(Optional.of(new com.example.entity.Test()));
        when(questions.findByTestIdOrderByNumber(1L)).thenReturn(List.of(
                TestQuestion.builder().id(10L).number(1).questionType(QuestionType.OBJECTIVE).build()));
        var recognizer = new MeasuringRecognizer();
        var service = new OmrService(tests, questions, mock(AuthorizationService.class), recognizer);
        byte[] pdf = Files.readAllBytes(Path.of(args[1]));
        var result = service.scan(1L, pdf);
        if (result.pages().size() != 30 || result.pages().stream().anyMatch(page ->
                !page.recognized() || page.marks().size() != 30 || page.marks().stream().anyMatch(mark -> !mark.status().equals("BLANK")))) {
            throw new AssertionError("Synthetic blank OMR recognition changed");
        }
        var digest = MessageDigest.getInstance("SHA-256");
        digest.update(result.toString().getBytes(StandardCharsets.UTF_8));
        var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        System.out.printf(java.util.Locale.ROOT,
                "{\"pages\":%d,\"pdfBytes\":%d,\"maxPageEndHeapMiB\":%.1f,\"afterScanHeapMiB\":%.1f,\"committedHeapMiB\":%.1f,\"sha256\":\"%s\"}%n",
                result.pages().size(), pdf.length, recognizer.maximum / 1048576.0,
                heap.getUsed() / 1048576.0, heap.getCommitted() / 1048576.0, HexFormat.of().formatHex(digest.digest()));
    }

    private static class MeasuringRecognizer extends OmrRecognizer {
        long maximum;
        @Override public Result read(BufferedImage image) {
            var result = super.read(image);
            maximum = Math.max(maximum, ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
            return result;
        }
    }
}
