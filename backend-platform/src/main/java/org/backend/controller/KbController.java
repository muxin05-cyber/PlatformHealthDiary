package org.backend.controller;

import org.backend.dto.KbChunkDto;
import org.backend.dto.KbDocumentDto;
import org.backend.dto.KbRestrictionsDto;
import org.backend.dto.KbRightsRequestDto;
import org.backend.dto.KbSearchHitDto;
import org.backend.exception.ApiErrors;
import org.backend.service.KbDocumentService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * База знаний опроса (docs/rag-agent-design.md, §9–10).
 *
 * Эндпоинты защищены тем же фильтром, что и остальной {@code /api/**}:
 * {@code accountId} приходит из серверной сессии, а не из тела запроса.
 *
 * Загрузка — единственный в проекте {@code multipart/form-data} эндпоинт:
 * документ весит мегабайты, и кодировать его в JSON base64 (как изображения до
 * v200) значило бы раздуть тело на треть. Пределы заданы в
 * {@code application.properties} и {@code helper.kb_file_formats}.
 */
@RestController
@RequestMapping("api/kb")
public class KbController {

    private final KbDocumentService documents;

    public KbController(KbDocumentService documents) {
        this.documents = documents;
    }

    /**
     * Что можно загрузить и почему нельзя иначе.
     *
     * Интерфейс рисует перечень ограничений из этого ответа, поэтому список
     * в UI и проверки на сервере — один источник данных.
     */
    @GetMapping("formats")
    public KbRestrictionsDto restrictions(@RequestAttribute("accountId") UUID accountId) {
        return documents.restrictions();
    }

    /**
     * Загрузить файл и привязать его к опросу.
     *
     * {@code rightsStatus} принимается ради совместимости контракта, но не
     * используется: документ всегда создаётся как {@code not_checked}, права
     * подтверждает администратор через {@code POST /documents/{id}/rights}.
     */
    @PostMapping(value = "documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<KbDocumentDto> upload(
            @RequestAttribute("accountId") UUID accountId,
            @RequestParam("file") MultipartFile file,
            @RequestParam("surveyId") String surveyId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "rightsStatus", required = false) String rightsStatus
    ) {
        KbDocumentDto document = documents.upload(
                accountId,
                requireUuid(surveyId, "опрос"),
                title,
                file,
                rightsStatus
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(document);
    }

    /** Документы опроса; без {@code surveyId} — все документы автора. */
    @GetMapping("documents")
    public List<KbDocumentDto> list(
            @RequestAttribute("accountId") UUID accountId,
            @RequestParam(value = "surveyId", required = false) String surveyId
    ) {
        return documents.list(accountId, optionalUuid(surveyId, "опрос"));
    }

    @GetMapping("documents/{documentId}")
    public KbDocumentDto document(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable("documentId") String documentId
    ) {
        return documents.find(accountId, requireUuid(documentId, "документ"));
    }

    /** Чанки в порядке следования: видно, как документ нарезан и с каким провенансом. */
    @GetMapping("documents/{documentId}/chunks")
    public List<KbChunkDto> chunks(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable("documentId") String documentId
    ) {
        return documents.chunks(accountId, requireUuid(documentId, "документ"));
    }

    /** Исходный файл: скачать или открыть в браузере. */
    @GetMapping("documents/{documentId}/file")
    public ResponseEntity<byte[]> file(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable("documentId") String documentId
    ) {
        KbDocumentService.StoredFile file = documents.file(accountId, requireUuid(documentId, "документ"));

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.mimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline()
                                .filename(file.fileName(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(file.bytes());
    }

    /**
     * Правовой статус документа.
     *
     * Отдельный вызов, а не поле загрузки: статус выставляют осознанно, когда
     * известна провенанс документа, — часто уже после загрузки.
     *
     * Доступ: только аккаунт с ролью {@code admin} ({@code users.account_roles}).
     * Владелец опроса, загрузивший файл, прав не подтверждает — он не может
     * включить свой документ в RAG сам; для остальных 403.
     *
     * Принимается и {@code code} справочника, и его {@code ui_code}
     * ({@code public-domain}, {@code permission-needed}): интерфейс присылает
     * второе, сервер отвечает первым.
     */
    @PostMapping("documents/{documentId}/rights")
    public KbDocumentDto rights(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable("documentId") String documentId,
            @RequestBody KbRightsRequestDto request
    ) {
        return documents.updateRights(
                accountId,
                requireUuid(documentId, "документ"),
                request == null ? null : request.rightsStatus()
        );
    }

    /** Удалить документ вместе с чанками и файлом. */
    @DeleteMapping("documents/{documentId}")
    public ResponseEntity<Void> delete(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable("documentId") String documentId
    ) {
        documents.delete(accountId, requireUuid(documentId, "документ"));
        return ResponseEntity.noContent().build();
    }

    /**
     * Поиск по чанкам (лексический, §5.4 шаг 2).
     *
     * В выдачу попадают только документы с подтверждёнными правами: документ
     * без правового статуса хранится, но источником ответа не становится.
     */
    @GetMapping("search")
    public List<KbSearchHitDto> search(
            @RequestAttribute("accountId") UUID accountId,
            @RequestParam("q") String query,
            @RequestParam(value = "surveyId", required = false) String surveyId
    ) {
        return documents.search(accountId, query, optionalUuid(surveyId, "опрос"));
    }

    private UUID requireUuid(String raw, String what) {
        UUID value = optionalUuid(raw, what);
        if (value == null) {
            throw ApiErrors.badRequest("Не указан " + what);
        }
        return value;
    }

    /**
     * Разбирает идентификатор вручную: иначе Spring отвечает своей ошибкой
     * преобразования, а пользователю нужен понятный текст.
     */
    private UUID optionalUuid(String raw, String what) {
        if (raw == null || raw.isBlank()) {
            return null;
        }

        try {
            return UUID.fromString(raw.strip().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiErrors.badRequest("Некорректный идентификатор (" + what + "): " + raw);
        }
    }
}
