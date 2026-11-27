package com.example.service.omr;

import com.example.entity.QuestionType;
import com.example.entity.TestQuestion;
import com.example.repository.TestQuestionRepository;
import com.example.repository.TestRepository;
import com.example.service.AuthorizationService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OmrServiceTest {
    private final TestRepository tests = mock(TestRepository.class);
    private final TestQuestionRepository questions = mock(TestQuestionRepository.class);
    private final AuthorizationService authorization = mock(AuthorizationService.class);
    private final OmrService service = new OmrService(tests, questions, authorization, new OmrRecognizer());

    private void prepareTest() {
        when(tests.findById(1L)).thenReturn(Optional.of(new com.example.entity.Test()));
        when(questions.findByTestIdOrderByNumber(1L)).thenReturn(List.of(
                TestQuestion.builder().id(10L).number(1).questionType(QuestionType.OBJECTIVE).build()));
    }

    @Test void shared_scan_images_and_form_resources_keep_answers_and_previews_after_rotation() throws Exception {
        prepareTest();
        var scan = service.scan(1L, scannedPdf());
        assertThat(scan.expectedQuestions()).singleElement().satisfies(q -> assertThat(q.id()).isEqualTo(10L));
        assertThat(scan.questions()).containsExactly(new OmrTypes.Question(1, false));
        assertThat(scan.pages()).hasSize(3);
        for (int i = 0; i < scan.pages().size(); i++) {
            var page = scan.pages().get(i);
            assertThat(page.number()).isEqualTo(i + 1);
            assertThat(page.recognized()).isTrue();
            assertThat(page.marks()).hasSize(30);
            assertThat(page.marks().getFirst().answer()).isEqualTo("1");
            assertThat(page.marks().subList(1, 30)).allSatisfy(mark -> assertThat(mark.status()).isEqualTo("BLANK"));
            byte[] jpeg = Base64.getDecoder().decode(page.preview().substring("data:image/jpeg;base64,".length()));
            var preview = ImageIO.read(new ByteArrayInputStream(jpeg));
            assertThat(preview.getWidth()).isEqualTo(1600);
            assertThat(preview.getHeight()).isEqualTo(1132);
        }
        verify(authorization).assertCanAccessTest(any());
    }

    @Test void malformed_pdf_releases_the_scan_slot_for_the_next_request() throws Exception {
        prepareTest();
        assertThatThrownBy(() -> service.scan(1L, "%PDF-invalid".getBytes(java.nio.charset.StandardCharsets.US_ASCII)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThat(service.scan(1L, scannedPdf()).pages()).hasSize(3);
    }

    static byte[] scannedPdf() throws Exception {
        try (var input = Objects.requireNonNull(OmrServiceTest.class.getResourceAsStream("/omr/2026omr.pdf"));
             var template = Loader.loadPDF(input.readAllBytes());
             var document = new PDDocument()) {
            var image = new PDFRenderer(template).renderImage(0, 1600f / template.getPage(0).getCropBox().getWidth());
            var pen = image.createGraphics();
            pen.setColor(Color.BLACK);
            pen.fillRect(830, 146, 11, 22);
            pen.dispose();
            var scan = JPEGFactory.createFromImage(document, image);
            var size = new PDRectangle(1600, 1132);
            var form = new PDFormXObject(document);
            form.setBBox(size);
            form.setResources(new PDResources());
            try (var content = new PDFormContentStream(form)) { content.drawImage(scan, 0, 0, 1600, 1132); }
            for (int i = 0; i < 3; i++) {
                var page = new PDPage(size);
                if (i == 2) page.setRotation(90);
                document.addPage(page);
                try (var content = new PDPageContentStream(document, page)) {
                    if (i == 0) content.drawImage(scan, 0, 0, 1600, 1132);
                    else content.drawForm(form);
                }
            }
            var output = new ByteArrayOutputStream();
            document.save(output);
            image.flush();
            return output.toByteArray();
        }
    }
}
