package org.backend.service;

import org.backend.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Картинки вопросов: формат по magic bytes, предел размера и запись файла с
 * метаданными в {@code media_assets}.
 *
 * Тест без Spring и без БД: JdbcTemplate — mock, каталог media — временный
 * ({@link TempDir}), поэтому за собой ничего не остаётся. Проверяются коды и
 * тексты, которые видит пользователь конструктора: 413 на большую картинку,
 * 400 на битую/чужого типа.
 */
class SurveyMediaServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID QUESTION = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID MEDIA = UUID.fromString("88888888-8888-8888-8888-888888888888");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private final SurveyDefinitionCodec codec = new SurveyDefinitionCodec(new ObjectMapper());

    @TempDir
    Path mediaDir;

    private SurveyMediaService media;

    @BeforeEach
    void setUp() {
        media = new SurveyMediaService(jdbc, codec, mediaDir.toString());
    }

    /** Тип картинки определяется по magic bytes, а не по заявленному mime. */
    @Test
    void imageTypeIsDetectedByMagicBytes() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
        byte[] webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.US_ASCII);
        byte[] gif = "GIF89a".getBytes(StandardCharsets.US_ASCII);

        assertEquals("image/png", SurveyMediaService.imageTypeOf(png));
        assertEquals("image/jpeg", SurveyMediaService.imageTypeOf(jpeg));
        assertEquals("image/webp", SurveyMediaService.imageTypeOf(webp));
        assertNull(SurveyMediaService.imageTypeOf(gif));
        assertNull(SurveyMediaService.imageTypeOf(new byte[]{0, 1, 2}));
    }

    /** Картинка больше 1 МБ — 413 до записи файла и строк в БД. */
    @Test
    void tooLargeImageIs413BeforeAnythingIsWritten() throws IOException {
        byte[] tooLarge = new byte[(int) SurveyMediaService.MAX_IMAGE_BYTES + 1];

        ApiException e = assertThrows(
                ApiException.class,
                () -> media.attachImage(QUESTION, ACCOUNT, questionWithImage(dataUrl("image/png", tooLarge)), true)
        );

        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, e.status());
        assertTrue(e.message().contains("Картинка вопроса больше 1 МБ"));
        verify(jdbc, never()).update(any(String.class), any(Object[].class));
        assertTrue(filesInMediaDir().isEmpty());
    }

    /** Заявленный тип не совпал с содержимым — 400, файл не пишется. */
    @Test
    void declaredTypeMustMatchContent() throws IOException {
        byte[] png = pngBytes();

        ApiException e = assertThrows(
                ApiException.class,
                () -> media.attachImage(QUESTION, ACCOUNT, questionWithImage(dataUrl("image/jpeg", png)), true)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("тип картинки не совпадает с содержимым"));
        assertTrue(filesInMediaDir().isEmpty());
    }

    /** Не PNG/JPEG/WebP — 400 «формат картинки не поддерживается». */
    @Test
    void unsupportedFormatIs400() {
        byte[] gif = "GIF89a".getBytes(StandardCharsets.US_ASCII);

        ApiException e = assertThrows(
                ApiException.class,
                () -> media.attachImage(QUESTION, ACCOUNT, questionWithImage(dataUrl("image/gif", gif)), true)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().contains("формат картинки не поддерживается"));
    }

    /** Корректная картинка: файл на диске, строка в media_assets, ссылка в вопросе. */
    @Test
    void validImageIsStoredOnceAndLinkedToQuestion() throws IOException {
        byte[] png = pngBytes();
        when(jdbc.query(
                contains("FROM surveys.media_assets"),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<UUID>>any(),
                any()
        )).thenReturn(null);
        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.media_assets"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(MEDIA);

        media.attachImage(QUESTION, ACCOUNT, questionWithImage(dataUrl("image/png", png)), true);

        List<Path> files = filesInMediaDir();
        assertEquals(1, files.size());
        assertTrue(files.get(0).getFileName().toString().endsWith(".png"));
        assertArrayEquals(png, Files.readAllBytes(files.get(0)));

        verify(jdbc).update(
                contains("UPDATE surveys.survey_template_questions SET image_media_id"),
                eq(MEDIA),
                eq(QUESTION)
        );
    }

    /** Копия/вилка уже сохранённого определения не проверяет размер повторно. */
    @Test
    void copyDoesNotRevalidateSize() {
        byte[] tooLarge = new byte[(int) SurveyMediaService.MAX_IMAGE_BYTES + 1];
        when(jdbc.query(
                contains("FROM surveys.media_assets"),
                org.mockito.ArgumentMatchers.<ResultSetExtractor<UUID>>any(),
                any()
        )).thenReturn(MEDIA);

        assertDoesNotThrow(() -> media.attachImage(
                QUESTION,
                ACCOUNT,
                questionWithImage(dataUrl("image/gif", tooLarge)),
                false
        ));

        verify(jdbc).update(
                contains("UPDATE surveys.survey_template_questions SET image_media_id"),
                eq(MEDIA),
                eq(QUESTION)
        );
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Настоящий PNG: сигнатура, размеры и декодирование проверяются по-настоящему. */
    private static byte[] pngBytes() throws IOException {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static String dataUrl(String mime, byte[] bytes) {
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    private static ObjectNode questionWithImage(String image) {
        ObjectNode question = new ObjectMapper().createObjectNode();
        question.put("text", "Вопрос");
        question.put("image", image);
        return question;
    }

    private List<Path> filesInMediaDir() throws IOException {
        try (Stream<Path> files = Files.list(mediaDir)) {
            return files.toList();
        }
    }
}
