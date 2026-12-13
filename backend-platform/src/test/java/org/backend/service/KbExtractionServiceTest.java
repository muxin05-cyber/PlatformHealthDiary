package org.backend.service;

import org.backend.exception.ApiException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ограничения разбора документов базы знаний (аудит P1-3): пределы zip-бомбы
 * POI, предел страниц PDF и обрыв накопления текста в DOCX.
 *
 * Файлы генерируются в памяти (PDFBox/POI — те же библиотеки, что в рабочем
 * коде), поэтому тесту не нужны ни БД, ни Spring, ни файлы на диске.
 */
class KbExtractionServiceTest {

    private final KbExtractionService service = new KbExtractionService();

    /**
     * Загрузка класса выставляет пределы POI: 50 МБ на запись архива,
     * 200 МБ текста и отношение распаковки 1:100. Без них DOCX с крошечным
     * сжатым и гигантским распакованным содержимым занимал бы всю память.
     */
    @Test
    void zipLimitsAreConfigured() {
        assertEquals(50L * 1024 * 1024, ZipSecureFile.getMaxEntrySize());
        assertEquals(200L * 1024 * 1024, ZipSecureFile.getMaxTextSize());
        assertEquals(0.01, ZipSecureFile.getMinInflateRatio(), 1e-9);
    }

    /** PDF на 301 страницу — 422 с пределом в тексте, до извлечения текста. */
    @Test
    void pdfWithTooManyPagesIs422() throws Exception {
        byte[] pdf = pdfWithPages(301);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.extract("pdf", pdf, "method.pdf")
        );

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.status());
        assertTrue(e.message().contains("301"));
        assertTrue(e.message().contains("предел 300"));
    }

    /** PDF в пределах страниц с текстом разбирается как раньше. */
    @Test
    void normalPdfIsExtracted() throws Exception {
        byte[] pdf = pdfWithPages(2, "Blood pressure measurement method. "
                + "Measure after five minutes of rest, sitting, on both arms, "
                + "twice with one minute interval between the measurements.");

        KbExtractionService.Extracted extracted = service.extract("pdf", pdf, "method.pdf");

        assertEquals(2, extracted.pageCount());
        assertFalse(extracted.segments().isEmpty());
    }

    /** Текст больше 3 000 000 знаков — 422 «слишком большой». */
    @Test
    void oversizedPlainTextIs422() {
        byte[] text = "а".repeat(3_000_100).getBytes(StandardCharsets.UTF_8);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.extract("text", text, "method.txt")
        );

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.status());
        assertTrue(e.message().contains("слишком большой"));
    }

    /**
     * DOCX с текстом сверх предела обрывается в цикле разбора: раньше объём
     * проверялся после того, как весь распакованный текст уже был в памяти.
     */
    @Test
    void docxWithTooMuchTextIs422() throws Exception {
        byte[] docx = docxWithText(1000, 3200);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.extract("docx", docx, "method.docx")
        );

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.status());
        assertTrue(e.message().contains("слишком большой"));
    }

    /** Обычный DOCX по-прежнему разбирается на сегменты. */
    @Test
    void normalDocxIsExtracted() throws Exception {
        byte[] docx = docxWithText(400, 3);

        KbExtractionService.Extracted extracted = service.extract("docx", docx, "method.docx");

        assertFalse(extracted.segments().isEmpty());
        assertTrue(extracted.note().contains("DOCX"));
    }

    /** Пустой PDF без текстового слоя отклоняется прежним сообщением (не 500). */
    @Test
    void pdfWithoutTextLayerIs422() throws Exception {
        byte[] pdf = pdfWithPages(3);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.extract("pdf", pdf, "scan.pdf")
        );

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.status());
        assertTrue(e.message().contains("текстового слоя"));
    }

    /** PDF с указанным числом пустых страниц. */
    private static byte[] pdfWithPages(int pages) throws Exception {
        return pdf(pages, null);
    }

    /** PDF с указанным числом страниц; {@code text} — строка на каждой странице. */
    private static byte[] pdfWithPages(int pages, String text) throws Exception {
        return pdf(pages, text);
    }

    private static byte[] pdf(int pages, String text) throws Exception {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {

            for (int page = 0; page < pages; page++) {
                PDPage pdfPage = new PDPage();
                document.addPage(pdfPage);

                if (text != null) {
                    try (PDPageContentStream content = new PDPageContentStream(document, pdfPage)) {
                        content.beginText();
                        content.setFont(PDType1Font.HELVETICA, 10);
                        content.newLineAtOffset(50, 700);
                        content.showText(text);
                        content.endText();
                    }
                }
            }

            document.save(output);
            return output.toByteArray();
        }
    }

    /** DOCX с указанным числом абзацев по указанному числу знаков. */
    private static byte[] docxWithText(int paragraphs, int chars) throws Exception {
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {

            String text = "а".repeat(chars);

            for (int index = 0; index < paragraphs; index++) {
                XWPFParagraph paragraph = document.createParagraph();
                paragraph.createRun().setText(text);
            }

            document.write(output);
            return output.toByteArray();
        }
    }
}
