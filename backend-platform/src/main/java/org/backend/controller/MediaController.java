package org.backend.controller;

import org.backend.exception.ApiErrors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Отдача картинок вопросов.
 *
 * В БД лежат только метаданные (surveys.media_assets), файл — в app.media.dir
 * по storage_key. Путь публичный: картинки запрашивает и браузерный
 * конструктор, и мобильный клиент, у которого загрузчик работает без
 * заголовка Authorization. Идентификатор — случайный UUID, перебирать
 * его бессмысленно.
 *
 * Отдаются только изображения из {@link #ALLOWED_IMAGE_TYPES}: mime и байты
 * приходят из клиентского data:-URL (аудит SEC-01, SEC-19), поэтому чужой
 * Content-Type наружу не уходит. Кэш приватный: картинка вопроса — часть
 * медицинского контента конкретного шаблона, общим кэшам её хранить незачем.
 */
@RestController
@RequestMapping("api/media")
public class MediaController {

    /**
     * Разрешённые типы и расширение для Content-Disposition. Всё остальное —
     * 415: явная ошибка полезнее 404, потому что не приходится угадывать,
     * «нет файла» это или «тип запрещён».
     */
    private static final Map<String, String> ALLOWED_IMAGE_TYPES = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/jpg", "jpg",
            "image/webp", "webp",
            "image/gif", "gif"
    );

    private final JdbcTemplate jdbc;
    private final Path mediaDirectory;

    public MediaController(
            JdbcTemplate jdbc,
            @Value("${app.media.dir:./media}") String mediaDir
    ) {
        this.jdbc = jdbc;
        this.mediaDirectory = Paths.get(mediaDir).toAbsolutePath().normalize();
    }

    @GetMapping("{id}")
    public ResponseEntity<byte[]> get(@PathVariable UUID id) {

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT mime_type, storage_key FROM surveys.media_assets WHERE id = ?",
                id
        );

        if (rows.isEmpty()) {
            throw ApiErrors.notFound("Картинка не найдена");
        }

        String mime = String.valueOf(rows.get(0).get("mime_type"));
        String storageKey = String.valueOf(rows.get(0).get("storage_key"));

        // Параметры после ';' отбрасываем: клиент мог записать
        // "image/png;charset=utf-8", но разрешение всё равно по типу.
        String normalizedMime = mime.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        String extension = ALLOWED_IMAGE_TYPES.get(normalizedMime);

        if (extension == null) {
            throw ApiErrors.unsupportedMediaType("Неподдерживаемый тип файла");
        }

        Path file = mediaDirectory.resolve(storageKey).normalize();

        if (!file.startsWith(mediaDirectory) || !Files.isRegularFile(file)) {
            throw ApiErrors.notFound("Файл картинки отсутствует");
        }

        byte[] bytes;
        try {
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw ApiErrors.internal("Не удалось прочитать файл");
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(normalizedMime))
                .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePrivate())
                // Браузер не должен переопределять тип и открывать файл как
                // HTML; имя — только UUID и известное расширение.
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Disposition", "inline; filename=\"" + id + "." + extension + "\"")
                .body(bytes);
    }
}
