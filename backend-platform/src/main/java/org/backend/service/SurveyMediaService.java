package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Картинки вопросов конструктора: приём data URL, проверки и {@code media_assets}.
 *
 * <p>Выделено из {@link ConstructorSurveyService} при распиле сервиса по
 * ответственностям ({@code docs/backend-refactor-plan.md}, §2.8). Картинка
 * приходит из конструктора как data URL (base64). Файл кладём в
 * {@code app.media.dir}, в БД — только метаданные; одинаковые картинки не
 * дублируются (UNIQUE sha256 в {@code media_assets}).
 *
 * <p>Для payload конструктора ({@code validate = true}) действуют проверки
 * (аудит P1-2): только PNG/JPEG/WebP, определённые по magic bytes (заявленный
 * в data URL тип сверяется с содержимым), не больше {@link #MAX_IMAGE_BYTES},
 * и картинка должна декодироваться. Раньше принималось что угодно и любого
 * размера: 6 МБ картинка сохранялась на диск и ещё раз — base64 в
 * {@code definition}.
 *
 * <p>Для копии и вилки приходит не пользовательский ввод, а уже сохранённое
 * определение ({@code validate = false}): размер и формат не перепроверяются,
 * иначе старый опрос с большой или gif-картинкой нельзя было бы ни
 * скопировать, ни форкнуть. Битые данные там просто пропускаются
 * с предупреждением, как было до правки.
 *
 * <p><b>Поведение не меняется:</b> порядок проверок, коды и тексты ошибок
 * перенесены из сервиса дословно — их видит пользователь конструктора.
 */
@Component
public class SurveyMediaService {

    /**
     * Предел картинки вопроса: 1 МБ. Картинка вопроса — иллюстрация, а не
     * скан: 1 МБ хватает для PNG/JPEG/WebP в разумном разрешении, а data URL
     * добавляет к ней ещё около трети. Вместе с пределом тела запроса
     * (app.constructor.max-body-mb) это закрывает «6 МБ картинку».
     */
    static final long MAX_IMAGE_BYTES = 1024L * 1024L;

    /** Разрешённые типы картинок вопроса — определяются по magic bytes. */
    private static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/webp"
    );

    private static final Logger log = LoggerFactory.getLogger(SurveyMediaService.class);

    private final JdbcTemplate jdbc;
    private final SurveyDefinitionCodec codec;
    private final Path mediaDirectory;

    public SurveyMediaService(
            JdbcTemplate jdbc,
            SurveyDefinitionCodec codec,
            @Value("${app.media.dir:./media}") String mediaDir
    ) {
        this.jdbc = jdbc;
        this.codec = codec;
        this.mediaDirectory = Paths.get(mediaDir).toAbsolutePath().normalize();
    }

    /**
     * Прикрепить {@code question.image} (data URL) к строке вопроса: файл —
     * на диск, метаданные — в {@code surveys.media_assets}, ссылка —
     * в {@code survey_template_questions.image_media_id}. Само
     * {@code definition} картинку сохраняет как есть: конструктор читает её
     * оттуда при открытии опроса.
     *
     * @param validate {@code true} — пользовательский payload, проверки
     *                 формата/размера/декодирования действуют;
     *                 {@code false} — копия/вилка уже сохранённого
     *                 определения, проверки не повторяются
     * @throws ApiException 413 — картинка больше предела,
     *                      400 — битая, пустая или не того типа
     */
    public void attachImage(UUID questionId, UUID accountId, JsonNode question, boolean validate) {

        String image = codec.str(question, "image");
        if (image == null || !image.startsWith("data:")) {
            return;
        }

        int comma = image.indexOf(',');
        if (comma < 0) {
            if (validate) {
                throw badImage("у картинки вопроса нет данных");
            }
            return;
        }

        String header = image.substring("data:".length(), comma);
        if (!header.contains("base64")) {
            if (validate) {
                throw badImage("картинка вопроса должна быть data URL с base64");
            }
            return;
        }

        String declared = header.split(";")[0].trim().toLowerCase(Locale.ROOT);
        byte[] bytes;

        try {
            bytes = Base64.getDecoder().decode(image.substring(comma + 1));
        } catch (IllegalArgumentException e) {
            if (validate) {
                throw badImage("картинка вопроса повреждена: base64 не читается");
            }
            log.warn("Битая картинка в вопросе, пропускаю: {}", e.getMessage());
            return;
        }

        if (bytes.length == 0) {
            if (validate) {
                throw badImage("картинка вопроса пустая");
            }
            return;
        }

        String mime;

        if (validate) {
            if (bytes.length > MAX_IMAGE_BYTES) {
                throw ApiErrors.payloadTooLarge(
                        "Картинка вопроса больше " + (MAX_IMAGE_BYTES / (1024L * 1024L)) + " МБ ("
                                + (bytes.length / 1024) + " КБ). Уменьшите изображение и повторите"
                );
            }

            String detected = imageTypeOf(bytes);
            if (detected == null) {
                throw badImage("формат картинки не поддерживается: нужны PNG, JPEG или WebP");
            }

            if (!ALLOWED_IMAGE_TYPES.contains(declared) || !sameImageType(declared, detected)) {
                throw badImage("тип картинки не совпадает с содержимым: заявлен «" + declared
                        + "», в файле " + detected);
            }

            if (!isDecodableImage(bytes, detected)) {
                throw badImage("картинка вопроса не декодируется: файл повреждён");
            }

            mime = detected;
        } else {
            // Копия/вилка: тип берём заявленный — так он и был сохранён.
            mime = declared;
        }

        String sha256 = sha256(bytes);

        UUID mediaId = jdbc.query(
                "SELECT id FROM surveys.media_assets WHERE sha256 = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
                sha256
        );

        if (mediaId == null) {
            String storageKey = sha256 + extensionFor(mime);

            try {
                Files.createDirectories(mediaDirectory);
                Files.write(mediaDirectory.resolve(storageKey), bytes);
            } catch (IOException e) {
                throw new IllegalStateException("Не удалось сохранить картинку вопроса", e);
            }

            mediaId = jdbc.queryForObject("""
                            INSERT INTO surveys.media_assets
                                (owner_kind, owner_id, mime_type, byte_size, sha256, storage_key, uploaded_by)
                            VALUES ('question', ?, ?, ?, ?, ?, ?)
                            RETURNING id
                            """,
                    UUID.class,
                    questionId,
                    mime,
                    bytes.length,
                    sha256,
                    storageKey,
                    accountId
            );
        }

        jdbc.update(
                "UPDATE surveys.survey_template_questions SET image_media_id = ? WHERE id = ?",
                mediaId,
                questionId
        );
    }

    /** 400 «Картинка вопроса …»: причина в тексте, статус — клиентская ошибка. */
    private static ApiException badImage(String reason) {
        return ApiErrors.badRequest("Картинка вопроса: " + reason);
    }

    /**
     * Тип картинки по magic bytes: PNG, JPEG, WebP. Расширению и
     * заявленному mime не доверяем — файл решает сам.
     *
     * @return mime или null, если тип не из разрешённых
     */
    static String imageTypeOf(byte[] bytes) {
        if (startsWithBytes(bytes, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) {
            return "image/png";
        }

        if (startsWithBytes(bytes, 0xFF, 0xD8, 0xFF)) {
            return "image/jpeg";
        }

        // RIFF....WEBP: 4 байта RIFF, 4 байта размера, затем WEBP.
        if (startsWithBytes(bytes, 0x52, 0x49, 0x46, 0x46)
                && bytes.length >= 12
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }

        return null;
    }

    private static boolean startsWithBytes(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }

        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }

        return true;
    }

    /** {@code image/jpg} — устаревший синоним {@code image/jpeg}. */
    private static boolean sameImageType(String declared, String detected) {
        String normalized = "image/jpg".equals(declared) ? "image/jpeg" : declared;
        return normalized.equals(detected);
    }

    /**
     * Декодируется ли картинка. PNG и JPEG проверяются ImageIO (битые файлы
     * не должны попадать в media), WebP — только сигнатурой: в JDK нет
     * декодера WebP, и «не декодируется» здесь означало бы «не поддерживается».
     */
    private static boolean isDecodableImage(byte[] bytes, String mime) {
        if ("image/webp".equals(mime)) {
            return true;
        }

        try (java.io.ByteArrayInputStream input = new java.io.ByteArrayInputStream(bytes)) {
            return javax.imageio.ImageIO.read(input) != null;
        } catch (IOException e) {
            return false;
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось посчитать sha256 картинки", e);
        }
    }

    private static String extensionFor(String mime) {
        return switch (mime) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "image/gif" -> ".gif";
            default -> ".jpg";
        };
    }
}
