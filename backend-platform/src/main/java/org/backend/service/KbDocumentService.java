package org.backend.service;

import org.backend.dto.KbChunkDto;
import org.backend.dto.KbDocumentDto;
import org.backend.dto.KbFileFormatDto;
import org.backend.dto.KbRestrictionsDto;
import org.backend.dto.KbSearchHitDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * База знаний опроса: загрузка документа, привязка к опросу, чанки и поиск.
 *
 * Документ живёт на сервере, а не в браузере: файл сохраняется в каталог
 * {@code app.kb.dir} под именем {@code <sha256>.<ext>}, метаданные — в
 * {@code helper.kb_documents}, нарезка — в {@code helper.kb_chunks}. Привязка
 * жёсткая: {@code survey_template_id} — часть документа, поэтому «документ без
 * опроса» не существует, а чужой опрос закрыт ({@link ConstructorSurveyService#requireOwnership}).
 *
 * Ограничения не зашиты в код: перечень форматов и лимиты читаются из
 * {@code helper.kb_file_formats} (данные, а не константы) — их же отдаёт
 * {@code GET /api/kb/formats} для интерфейса, поэтому список в UI не может
 * разойтись с тем, что реально проверяется при загрузке.
 *
 * Поиск в v200 — только лексический ({@code tsvector('russian')} + {@code ts_rank},
 * шаг 2 из §5.4). Векторов нет: embeddings, ONNX и Qdrant в проекте сознательно
 * отсутствуют (см. {@code application.properties}), поэтому «семантический»
 * поиск здесь не изображается. В выдачу попадают только документы со статусом
 * {@code permitted} или {@code public_domain} — правило §15: неиндексируемые
 * права не должны попадать в источники ответа.
 */
@Service
public class KbDocumentService {

    private static final Logger log = LoggerFactory.getLogger(KbDocumentService.class);

    /**
     * Правовые статусы, при которых документ может быть источником ответа
     * (docs/rag-agent-design.md, §15). Остальные статусы хранятся, но не цитируются.
     */
    static final List<String> INDEXABLE_RIGHTS = List.of("permitted", "public_domain");

    /** Статус по умолчанию при загрузке: права ещё не проверены человеком. */
    private static final String DEFAULT_RIGHTS = "not_checked";

    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_SEARCH_RESULTS = 10;
    private static final int MAX_QUERY_LENGTH = 200;

    /**
     * Предел имени файла: 255 — общий предел имени в файловых системах
     * (NTFS/ext4). Имя показывается в карточке документа и в заголовке
     * {@code Content-Disposition}, а не только хранится в БД, поэтому мусорное
     * имя в несколько килобайт отклоняется на входе, а не ломает отдачу файла.
     */
    private static final int MAX_FILE_NAME_LENGTH = 255;

    private final JdbcTemplate jdbc;
    private final ConstructorSurveyService constructorSurveys;
    private final KbExtractionService extraction;
    private final KbTextChunker chunker;
    private final SurveyAccessGuard accessGuard;
    private final Path kbDirectory;
    private final int maxDocumentsPerSurvey;
    private final int maxRequestSizeMb;

    public KbDocumentService(
            JdbcTemplate jdbc,
            ConstructorSurveyService constructorSurveys,
            KbExtractionService extraction,
            KbTextChunker chunker,
            SurveyAccessGuard accessGuard,
            @Value("${app.kb.dir:./kb}") String kbDir,
            @Value("${app.kb.max-documents-per-survey:25}") int maxDocumentsPerSurvey,
            @Value("${app.kb.max-request-size-mb:26}") int maxRequestSizeMb
    ) {
        this.jdbc = jdbc;
        this.constructorSurveys = constructorSurveys;
        this.extraction = extraction;
        this.chunker = chunker;
        this.accessGuard = accessGuard;
        this.kbDirectory = Paths.get(kbDir).toAbsolutePath().normalize();
        this.maxDocumentsPerSurvey = maxDocumentsPerSurvey;
        this.maxRequestSizeMb = maxRequestSizeMb;
    }

    /** Файл с диска вместе с типом содержимого — для отдачи в браузер. */
    public record StoredFile(byte[] bytes, String mimeType, String fileName, String extension) {
    }

    // ------------------------------------------------------------ ограничения

    /**
     * Перечень ограничений: форматы, правовые статусы, правила.
     *
     * Один ответ отвечает и на «что можно загрузить», и на «почему нельзя».
     * Правила сформулированы рядом с проверками, которые их реализуют.
     */
    public KbRestrictionsDto restrictions() {
        List<KbFileFormatDto> formats = jdbc.query("""
                        SELECT extension, mime_type, label, max_size_mb, extractor, note
                          FROM helper.kb_file_formats
                         WHERE is_active = true
                         ORDER BY CASE extractor WHEN 'pdf' THEN 1 WHEN 'docx' THEN 2 ELSE 3 END,
                                  extension
                        """,
                (rs, rowNum) -> new KbFileFormatDto(
                        rs.getString("extension"),
                        rs.getString("mime_type"),
                        rs.getString("label"),
                        rs.getInt("max_size_mb"),
                        rs.getString("extractor"),
                        rs.getString("note")
                ));

        List<KbRestrictionsDto.KbRightStatusDto> rights = jdbc.query("""
                        SELECT code, display_name
                          FROM surveys.rights_statuses
                         WHERE is_active = true
                         ORDER BY code
                        """,
                (rs, rowNum) -> new KbRestrictionsDto.KbRightStatusDto(
                        rs.getString("code"),
                        rs.getString("display_name"),
                        INDEXABLE_RIGHTS.contains(rs.getString("code"))
                ));

        List<String> limits = new ArrayList<>();
        limits.add("PDF принимается только с текстовым слоем: сканы и фотографии страниц "
                + "отклоняются, OCR на сервере нет.");
        limits.add("DOCX — формат Word 2007 и новее. Старый .doc не поддерживается.");
        limits.add("TXT и Markdown — только в UTF-8. Windows-1251 и другие кодировки отклоняются.");
        limits.add("Документ привязывается к одному опросу и виден только автору этого опроса.");
        limits.add("Одинаковый файл нельзя прикрепить к одному опросу дважды: "
                + "проверка по контрольной сумме sha256.");
        limits.add("В поиск и цитаты попадают только документы со статусом "
                + "«" + rightsLabel(rights, "permitted") + "» или «" + rightsLabel(rights, "public_domain")
                + "». Остальные хранятся, но источником ответа не становятся.");
        limits.add("Не больше " + maxDocumentsPerSurvey + " документов на один опрос.");
        limits.add("Размер запроса на загрузку — до " + maxRequestSizeMb
                + " МБ вместе со служебными полями формы.");

        return new KbRestrictionsDto(formats, rights, limits, maxDocumentsPerSurvey, maxRequestSizeMb);
    }

    private String rightsLabel(List<KbRestrictionsDto.KbRightStatusDto> rights, String code) {
        for (KbRestrictionsDto.KbRightStatusDto right : rights) {
            if (right.code().equals(code)) {
                return right.label();
            }
        }
        return code;
    }

    // --------------------------------------------------------------- загрузка

    /**
     * Загружает документ и сразу привязывает его к опросу.
     *
     * Порядок важен: сначала проверки, затем разбор в память, затем запись в БД
     * и только потом файл на диск. Если разбор не удался, ни строки, ни файла
     * не остаётся — «полузагруженных» документов не бывает.
     *
     * @param accountId  текущий аккаунт (владелец опроса)
     * @param surveyId   опрос, к которому привязывается документ
     * @param title      название документа (пусто — из имени файла)
     * @param file       сам файл
     * @param rightsStatus не используется: при загрузке документ всегда
     *                   сохраняется как {@code not_checked}, а права подтверждает
     *                   администратор отдельным вызовом
     *                   ({@link #updateRights}). Параметр оставлен, чтобы не
     *                   менять контракт {@code POST /api/kb/documents}.
     */
    @Transactional
    public KbDocumentDto upload(
            UUID accountId,
            UUID surveyId,
            String title,
            MultipartFile file,
            String rightsStatus
    ) {
        if (surveyId == null) {
            throw ApiErrors.badRequest("Не выбран опрос");
        }
        if (file == null || file.isEmpty()) {
            throw ApiErrors.badRequest("Файл не выбран или пуст");
        }

        constructorSurveys.requireOwnership(accountId, surveyId);

        String fileName = requireFileName(file.getOriginalFilename());
        String extension = extensionOf(fileName);
        KbFileFormatDto format = requireFormat(extension);

        long maxBytes = format.maxSizeMb() * 1024L * 1024L;
        if (file.getSize() > maxBytes) {
            throw ApiErrors.payloadTooLarge(
                    "Файл больше " + format.maxSizeMb() + " МБ: для " + format.label()
                            + " это предел"
            );
        }

        byte[] bytes = readBytes(file);
        requireMagic(format, bytes);

        // Права подтверждает администратор, а не автор файла: правило проекта
        // «файл врача не попадает в RAG без подтверждённых прав». Поэтому статус
        // из формы не читается вообще — даже «permitted» от владельца опроса
        // сохраняется как not_checked, а не как разрешение.
        String rights = DEFAULT_RIGHTS;
        requireDocumentsLimit(surveyId);

        String sha256 = sha256(bytes);
        requireNotDuplicate(surveyId, sha256);

        KbExtractionService.Extracted extracted = extraction.extract(
                format.extractor(),
                bytes,
                fileName
        );
        List<KbTextChunker.Chunk> chunks = chunker.chunk(extracted.segments());

        String storageKey = sha256 + "." + extension;
        String documentTitle = normalizeTitle(title, fileName);

        UUID versionId = currentVersionId(surveyId);
        UUID methodologyVersionId = methodologyVersionId(versionId);

        UUID documentId;
        try {
            documentId = jdbc.queryForObject("""
                            INSERT INTO helper.kb_documents (
                                survey_template_id, survey_version_id, methodology_version_id,
                                title, file_name, mime_type, extension, size_bytes, storage_key,
                                sha256, rights_status, language_code, status, extract_note,
                                page_count, chunk_count, token_count, uploaded_by
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ru', 'chunked', ?, ?, ?, ?, ?)
                            RETURNING id
                            """,
                    UUID.class,
                    surveyId,
                    versionId,
                    methodologyVersionId,
                    documentTitle,
                    fileName,
                    format.mimeType(),
                    extension,
                    bytes.length,
                    storageKey,
                    sha256,
                    rights,
                    extracted.note(),
                    extracted.pageCount(),
                    chunks.size(),
                    totalTokens(chunks),
                    accountId
            );
        } catch (DataIntegrityViolationException e) {
            // Из всех нарушений целостности здесь ожидаемо одно — UNIQUE
            // (survey_template_id, sha256). Остальные (чужой/удалённый опрос,
            // несовпадение FK) — не «дубликат файла», и отвечать на них 409
            // «Такой файл уже прикреплён» значит врать пользователю. Текст SQL
            // наружу не уходит: GlobalExceptionHandler отдаёт только свой.
            if (isDuplicateDocument(e)) {
                throw ApiErrors.conflict("Такой файл уже прикреплён к этому опросу");
            }

            log.error("kb: не удалось сохранить документ для опроса {}", surveyId, e);
            throw ApiErrors.internal("Не удалось сохранить документ: операция отклонена базой данных");
        }

        insertChunks(documentId, chunks);
        storeOnDisk(storageKey, bytes);

        log.info("kb: документ {} ({} чанков, {} КБ) привязан к опросу {}",
                documentId, chunks.size(), bytes.length / 1024, surveyId);

        return find(accountId, documentId);
    }

    private void insertChunks(UUID documentId, List<KbTextChunker.Chunk> chunks) {
        List<Object[]> batch = new ArrayList<>(chunks.size());
        int ordinal = 1;

        for (KbTextChunker.Chunk chunk : chunks) {
            batch.add(new Object[]{
                    documentId,
                    ordinal++,
                    chunk.headingPath(),
                    chunk.page(),
                    chunk.text(),
                    chunk.tokenCount()
            });
        }

        jdbc.batchUpdate("""
                INSERT INTO helper.kb_chunks (doc_id, ordinal, heading_path, page, text, token_count)
                VALUES (?, ?, ?, ?, ?, ?)
                """, batch);
    }

    private void storeOnDisk(String storageKey, byte[] bytes) {
        try {
            Files.createDirectories(kbDirectory);
            Path target = kbDirectory.resolve(storageKey).normalize();

            // Защита от выхода за каталог: sha256.ext всегда плоское имя,
            // но normalize + startsWith дешевле доверия к входным данным.
            if (!target.startsWith(kbDirectory)) {
                throw ApiErrors.internal("Не удалось сохранить файл документа");
            }

            // Одинаковый файл в другом опросе уже лежит под тем же именем.
            if (!Files.exists(target)) {
                Files.write(target, bytes);
            }
        } catch (IOException e) {
            log.error("kb: не удалось записать файл {}", storageKey, e);
            throw ApiErrors.internal("Не удалось сохранить файл документа на сервере");
        }
    }

    private byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw ApiErrors.badRequest("Не удалось прочитать загруженный файл");
        }
    }

    /**
     * Сверка расширения с содержимым: переименованный .txt в .pdf не должен
     * доходить до PDFBox. Содержимое решает, расширение только подсказывает.
     */
    private void requireMagic(KbFileFormatDto format, byte[] bytes) {
        if ("pdf".equals(format.extractor()) && !startsWith(bytes, "%PDF-")) {
            throw ApiErrors.unsupportedMediaType("Файл с расширением .pdf не является PDF");
        }

        if ("docx".equals(format.extractor()) && !(bytes.length > 2 && bytes[0] == 'P' && bytes[1] == 'K')) {
            throw ApiErrors.unsupportedMediaType("Файл с расширением .docx не является DOCX (Word 2007 и новее)");
        }
    }

    private boolean startsWith(byte[] bytes, String prefix) {
        byte[] expected = prefix.getBytes(StandardCharsets.US_ASCII);
        if (bytes.length < expected.length) {
            return false;
        }

        for (int i = 0; i < expected.length; i++) {
            if (bytes[i] != expected[i]) {
                return false;
            }
        }

        return true;
    }

    private KbFileFormatDto requireFormat(String extension) {
        if (extension.isEmpty()) {
            throw ApiErrors.unsupportedMediaType("У файла нет расширения. Допустимые форматы: " + allowedList());
        }

        List<KbFileFormatDto> found = jdbc.query("""
                        SELECT extension, mime_type, label, max_size_mb, extractor, note
                          FROM helper.kb_file_formats
                         WHERE extension = ? AND is_active = true
                        """,
                (rs, rowNum) -> new KbFileFormatDto(
                        rs.getString("extension"),
                        rs.getString("mime_type"),
                        rs.getString("label"),
                        rs.getInt("max_size_mb"),
                        rs.getString("extractor"),
                        rs.getString("note")
                ),
                extension
        );

        if (found.isEmpty()) {
            throw ApiErrors.unsupportedMediaType("Формат «" + extension + "» не поддерживается. Допустимые форматы: " + allowedList());
        }

        return found.get(0);
    }

    private String allowedList() {
        List<String> labels = new ArrayList<>();
        jdbc.query("SELECT label FROM helper.kb_file_formats WHERE is_active = true ORDER BY label",
                rs -> {
                    labels.add(rs.getString(1));
                });

        return labels.isEmpty() ? "нет доступных форматов" : String.join(", ", labels);
    }

    /**
     * Приводит присланный статус к коду справочника.
     *
     * Интерфейс конструктора присылает не {@code code}, а {@code ui_code} —
     * второй ключ того же справочника {@code surveys.rights_statuses}:
     * {@code public-domain}, {@code permission-needed}, {@code unchecked}
     * (см. {@code builder-medical-methodology.js}). Поэтому значение ищется по
     * обоим ключам: иначе {@code POST /api/kb/documents/{id}/rights} с
     * {@code public-domain} отвечал 400, хотя это значение есть в словаре
     * проекта. Новых кодов и таблиц не заводится — словарь остаётся один.
     *
     * @param rightsStatus код или ui_code, регистр не важен
     * @return код из {@code code}: {@code not_checked}, {@code permitted},
     *         {@code restricted}, {@code public_domain} или {@code unknown}
     * @throws ApiException 400, если значения нет в справочнике
     */
    private String normalizeRights(String rightsStatus) {
        if (rightsStatus == null || rightsStatus.isBlank()) {
            return DEFAULT_RIGHTS;
        }

        String raw = rightsStatus.strip().toLowerCase(Locale.ROOT);
        List<String> codes = jdbc.query("""
                        SELECT code
                          FROM surveys.rights_statuses
                         WHERE is_active = true
                           AND (lower(code) = ? OR lower(ui_code) = ?)
                        """,
                (rs, rowNum) -> rs.getString(1),
                raw,
                raw
        );

        if (codes.isEmpty()) {
            throw ApiErrors.badRequest("Неизвестный правовой статус: " + rightsStatus);
        }

        return codes.get(0);
    }

    private void requireDocumentsLimit(UUID surveyId) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM helper.kb_documents
                 WHERE survey_template_id = ? AND status <> 'archived'
                """, Integer.class, surveyId);

        if (count != null && count >= maxDocumentsPerSurvey) {
            throw ApiErrors.conflict(
                    "К опросу уже прикреплено " + count + " документов: предел "
                            + maxDocumentsPerSurvey + ". Удалите ненужный документ"
            );
        }
    }

    private void requireNotDuplicate(UUID surveyId, String sha256) {
        Integer count = jdbc.queryForObject("""
                SELECT count(*) FROM helper.kb_documents
                 WHERE survey_template_id = ? AND sha256 = ?
                """, Integer.class, surveyId, sha256);

        if (count != null && count > 0) {
            throw ApiErrors.conflict("Такой файл уже прикреплён к этому опросу (совпала контрольная сумма)");
        }
    }

    /**
     * Нарушение UNIQUE {@code (survey_template_id, sha256)} — и только оно.
     *
     * Основной признак — SQLSTATE {@code 23505} (unique_violation): он не зависит
     * от локали сервера БД и от конкретного JDBC-драйвера, потому что
     * {@code java.sql.SQLException} есть у любой реализации. Текст причины
     * («duplicate key value violates unique constraint
     * "kb_documents_survey_template_id_sha256_key"») проверяется как запасной
     * признак — на случай обёртки, где SQLSTATE не сохранился.
     */
    private boolean isDuplicateDocument(DataIntegrityViolationException e) {
        Throwable cause = e.getMostSpecificCause();

        if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
            return true;
        }

        String message = cause == null ? null : cause.getMessage();
        if (message == null) {
            return false;
        }

        String lower = message.toLowerCase(Locale.ROOT);
        return lower.contains("duplicate key")
                || lower.contains("23505")
                || lower.contains("kb_documents_survey_template_id_sha256");
    }

    /** Версия опроса на момент загрузки: документ ссылается на снимок. */
    private UUID currentVersionId(UUID surveyId) {
        List<UUID> ids = jdbc.query("""
                        SELECT id FROM surveys.survey_template_versions
                         WHERE survey_template_id = ?
                         ORDER BY version_number DESC
                         LIMIT 1
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                surveyId
        );

        return ids.isEmpty() ? null : ids.get(0);
    }

    private UUID methodologyVersionId(UUID versionId) {
        if (versionId == null) {
            return null;
        }

        List<UUID> ids = jdbc.query(
                "SELECT methodology_version_id FROM surveys.survey_template_versions WHERE id = ?",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                versionId
        );

        return ids.isEmpty() ? null : ids.get(0);
    }

    private String normalizeTitle(String title, String fileName) {
        String value = title == null ? "" : title.strip();
        if (value.isEmpty()) {
            int dot = fileName.lastIndexOf('.');
            value = dot > 0 ? fileName.substring(0, dot) : fileName;
        }

        if (value.length() > MAX_TITLE_LENGTH) {
            value = value.substring(0, MAX_TITLE_LENGTH).strip();
        }

        return value.isEmpty() ? "Документ" : value;
    }

    /**
     * Имя файла для карточки: без путей, непустое и не длиннее
     * {@link #MAX_FILE_NAME_LENGTH}.
     *
     * Пустое имя — это файл без расширения и без подписи; такой документ нельзя
     * ни выбрать форматом, ни показать в списке осмысленно, поэтому 400. Слишком
     * длинное имя отклоняется тоже 400: {@code file_name} уходит в заголовок
     * {@code Content-Disposition} и в карточку документа.
     */
    private String requireFileName(String original) {
        if (original == null || original.isBlank()) {
            throw ApiErrors.badRequest("У файла нет имени: выберите файл с именем (например, «методика.pdf»)");
        }

        String name = safeFileName(original);
        if (name.length() > MAX_FILE_NAME_LENGTH) {
            throw ApiErrors.badRequest(
                    "Слишком длинное имя файла: " + name.length() + " знаков, предел "
                            + MAX_FILE_NAME_LENGTH + ". Переименуйте файл и повторите загрузку"
            );
        }

        return name;
    }

    private String safeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "document";
        }

        // Имя файла приходит от клиента: оставляем только последний сегмент.
        String name = original.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }

        return name.isBlank() ? "document" : name.strip();
    }

    private String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }

        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT).strip();
    }

    private String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw ApiErrors.internal("Не удалось посчитать контрольную сумму файла");
        }
    }

    private int totalTokens(List<KbTextChunker.Chunk> chunks) {
        int total = 0;
        for (KbTextChunker.Chunk chunk : chunks) {
            total += chunk.tokenCount();
        }
        return total;
    }

    // ----------------------------------------------------------------- чтение

    /** Документы опроса (или все документы автора, если опрос не задан). */
    public List<KbDocumentDto> list(UUID accountId, UUID surveyId) {
        if (surveyId != null) {
            constructorSurveys.requireOwnership(accountId, surveyId);
        }

        return jdbc.query("""
                        SELECT d.id, d.survey_template_id, t.title AS survey_title, d.survey_version_id,
                               d.title, d.file_name, d.mime_type, d.extension, d.size_bytes, d.sha256,
                               d.rights_status, d.status, d.page_count, d.chunk_count, d.token_count,
                               d.extract_note, d.uploaded_at
                          FROM helper.kb_documents d
                          JOIN surveys.survey_templates t ON t.id = d.survey_template_id
                         WHERE t.created_by_account_id = ?
                           AND d.status <> 'archived'
                           AND (CAST(? AS uuid) IS NULL OR d.survey_template_id = CAST(? AS uuid))
                         ORDER BY d.uploaded_at DESC
                        """,
                DOCUMENT_MAPPER,
                accountId,
                surveyId == null ? null : surveyId.toString(),
                surveyId == null ? null : surveyId.toString()
        );
    }

    /** Один документ; чужой или несуществующий — {@code 404}. */
    public KbDocumentDto find(UUID accountId, UUID documentId) {
        List<KbDocumentDto> found = jdbc.query("""
                        SELECT d.id, d.survey_template_id, t.title AS survey_title, d.survey_version_id,
                               d.title, d.file_name, d.mime_type, d.extension, d.size_bytes, d.sha256,
                               d.rights_status, d.status, d.page_count, d.chunk_count, d.token_count,
                               d.extract_note, d.uploaded_at
                          FROM helper.kb_documents d
                          JOIN surveys.survey_templates t ON t.id = d.survey_template_id
                         WHERE d.id = ? AND t.created_by_account_id = ?
                        """,
                DOCUMENT_MAPPER,
                documentId,
                accountId
        );

        if (found.isEmpty()) {
            throw ApiErrors.notFound(ApiErrors.DOCUMENT_NOT_FOUND);
        }

        return found.get(0);
    }

    private static final org.springframework.jdbc.core.RowMapper<KbDocumentDto> DOCUMENT_MAPPER =
            (rs, rowNum) -> new KbDocumentDto(
                    rs.getObject("id", UUID.class),
                    rs.getObject("survey_template_id", UUID.class),
                    rs.getString("survey_title"),
                    rs.getObject("survey_version_id", UUID.class),
                    rs.getString("title"),
                    rs.getString("file_name"),
                    rs.getString("mime_type"),
                    rs.getString("extension"),
                    rs.getLong("size_bytes"),
                    rs.getString("sha256"),
                    rs.getString("rights_status"),
                    rs.getString("status"),
                    rs.getInt("page_count"),
                    rs.getInt("chunk_count"),
                    rs.getInt("token_count"),
                    rs.getString("extract_note"),
                    rs.getObject("uploaded_at", OffsetDateTime.class)
            );

    /** Чанки документа в порядке следования — для проверки нарезки глазами. */
    public List<KbChunkDto> chunks(UUID accountId, UUID documentId) {
        find(accountId, documentId);

        return jdbc.query("""
                        SELECT id, ordinal, heading_path, page, token_count, text
                          FROM helper.kb_chunks
                         WHERE doc_id = ?
                         ORDER BY ordinal
                        """,
                (rs, rowNum) -> new KbChunkDto(
                        rs.getObject("id", UUID.class),
                        rs.getInt("ordinal"),
                        rs.getString("heading_path"),
                        (Integer) rs.getObject("page"),
                        rs.getInt("token_count"),
                        rs.getString("text")
                ),
                documentId
        );
    }

    /** Сам файл — для скачивания и просмотра исходника. */
    public StoredFile file(UUID accountId, UUID documentId) {
        KbDocumentDto document = find(accountId, documentId);

        List<String> keys = jdbc.query(
                "SELECT storage_key FROM helper.kb_documents WHERE id = ?",
                (rs, rowNum) -> rs.getString(1),
                documentId
        );

        if (keys.isEmpty() || keys.get(0) == null) {
            throw ApiErrors.notFound("Файл документа не найден");
        }

        Path path = kbDirectory.resolve(keys.get(0)).normalize();
        if (!path.startsWith(kbDirectory) || !Files.isRegularFile(path)) {
            throw ApiErrors.notFound("Файл документа отсутствует на сервере");
        }

        try {
            return new StoredFile(
                    Files.readAllBytes(path),
                    document.mimeType(),
                    document.fileName(),
                    document.extension()
            );
        } catch (IOException e) {
            log.error("kb: не удалось прочитать файл документа {}", documentId, e);
            throw ApiErrors.internal("Не удалось прочитать файл документа");
        }
    }

    /**
     * Смена правового статуса — единственное редактируемое поле документа.
     *
     * Права подтверждает администратор, а не автор файла: роль проверяется
     * первой, до обращения к самому документу, поэтому автор опроса без роли
     * {@code admin} получает 403, даже если это его собственный документ.
     * Владение опросом по-прежнему проверяется внутри {@link #find} — 404 для
     * чужого документа, чтобы не выдавать его существование.
     *
     * Следствие: администратор-ревьюер, не владеющий опросом, получит 404.
     * Разбор чужих заявок — это серверная очередь проверки
     * ({@code docs/rag-transfer-status.md}, §6), а не расширение этого
     * эндпоинта: выдавать метаданные любого документа всем администраторам
     * здесь значило бы обойти будущую очередь.
     */
    public KbDocumentDto updateRights(UUID accountId, UUID documentId, String rightsStatus) {
        accessGuard.requireAdmin(accountId);

        if (rightsStatus == null || rightsStatus.isBlank()) {
            throw ApiErrors.badRequest("Не указан правовой статус");
        }

        find(accountId, documentId);
        String rights = normalizeRights(rightsStatus);

        jdbc.update(
                "UPDATE helper.kb_documents SET rights_status = ? WHERE id = ?",
                rights,
                documentId
        );

        return find(accountId, documentId);
    }

    /**
     * Удаляет документ, его чанки и файл, если он больше никем не используется.
     *
     * Файл лежит под общим именем {@code <sha256>.<ext>}, поэтому перед
     * удалением с диска проверяем, не ссылается ли на него документ другого опроса.
     *
     * Чужой документ неотличим от несуществующего: 404, а не 403 — иначе по
     * коду ответа можно перебирать идентификаторы и узнавать, что документ есть.
     *
     * Файл удаляется только после коммита: если транзакция откатится, строка
     * документа останется, и удалённый заранее файл сделал бы её битой.
     */
    @Transactional
    public void delete(UUID accountId, UUID documentId) {
        /*
         * Один JOIN вместо прежней пары запросов («найти документ» + «проверить
         * владельца»): guard сразу возвращает документ, владельца и storage_key.
         * Код ответа прежний — 404, чужой документ неотличим от несуществующего
         * (нельзя перебирать идентификаторы по коду ответа).
         */
        SurveyAccessGuard.KbDocumentOwner document =
                accessGuard.requireDocumentOwnerOrNotFound(
                        accountId,
                        documentId,
                        ApiErrors.DOCUMENT_NOT_FOUND
                );

        jdbc.update("DELETE FROM helper.kb_documents WHERE id = ?", documentId);

        deleteFileAfterCommit(document.storageKey());

        log.info("kb: документ {} удалён", documentId);
    }

    /**
     * Откладывает удаление файла до коммита транзакции.
     *
     * Без активной транзакции (вызов не через прокси) удаляем сразу: молча
     * терять удаление файла хуже, чем удалить его при уже применённой строке.
     */
    private void deleteFileAfterCommit(String storageKey) {
        if (storageKey == null) {
            return;
        }

        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deleteStoredFile(storageKey);
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deleteStoredFile(storageKey);
            }
        });
    }

    /** Удаляет файл, если на него больше не ссылается ни один документ. */
    private void deleteStoredFile(String storageKey) {
        Path path = kbDirectory.resolve(storageKey).normalize();

        // Имя файла приходит из БД, но проверка та же, что при записи и чтении:
        // удалять можно только внутри app.kb.dir.
        if (!path.startsWith(kbDirectory)) {
            log.warn("kb: путь файла вне каталога базы знаний, удаление отменено: {}", storageKey);
            return;
        }

        try {
            Integer remaining = jdbc.queryForObject(
                    "SELECT count(*) FROM helper.kb_documents WHERE storage_key = ?",
                    Integer.class,
                    storageKey
            );

            if (remaining == null || remaining == 0) {
                Files.deleteIfExists(path);
            }
        } catch (IOException | RuntimeException e) {
            // Уборка мусора после коммита: файл без строки в БД безопасен,
            // он не попадёт в выдачу. Ронять уже принятый запрос из-за неё
            // нельзя, поэтому здесь только лог.
            log.warn("kb: не удалось удалить файл {} с диска", storageKey, e);
        }
    }

    // -----------------------------------------------------------------  поиск

    /**
     * Лексический поиск по чанкам (шаг 2 из §5.4).
     *
     * Находит точные словоформы, а не смысл: синонимы и перифразы здесь не
     * ловятся, и это ограничение названо в ответе, а не спрятано. Ранжирование —
     * {@code ts_rank}; {@code score} сравним только внутри одного запроса.
     *
     * Из выдачи исключены архивные документы и документы архивных опросов —
     * то же правило, что в {@link #list}: архивирование убирает документ из
     * источников ответа, не стирая его. Иначе архивный документ с
     * подтверждёнными правами продолжал бы цитироваться.
     */
    public List<KbSearchHitDto> search(UUID accountId, String query, UUID surveyId) {
        String text = query == null ? "" : query.strip();

        if (text.isEmpty()) {
            throw ApiErrors.badRequest("Пустой поисковый запрос");
        }
        if (text.length() > MAX_QUERY_LENGTH) {
            throw ApiErrors.badRequest("Слишком длинный запрос: до " + MAX_QUERY_LENGTH + " знаков");
        }
        if (text.chars().noneMatch(Character::isLetterOrDigit)) {
            throw ApiErrors.badRequest("В запросе нет слов: введите хотя бы одно слово");
        }

        if (surveyId != null) {
            constructorSurveys.requireOwnership(accountId, surveyId);
        }

        return jdbc.query("""
                        WITH q AS (SELECT websearch_to_tsquery('russian', ?) AS query)
                        SELECT c.id AS chunk_id, d.id AS doc_id, d.title, c.ordinal,
                               c.heading_path, c.page,
                               ts_rank(c.tsv, q.query) AS score,
                               ts_headline('russian', c.text, q.query,
                                           'StartSel=«,StopSel=»,MaxWords=45,MinWords=12,ShortWord=3') AS snippet
                          FROM helper.kb_chunks c
                          JOIN helper.kb_documents d ON d.id = c.doc_id
                          JOIN surveys.survey_templates t ON t.id = d.survey_template_id
                          CROSS JOIN q
                         WHERE c.tsv @@ q.query
                           AND t.created_by_account_id = ?
                           AND d.rights_status IN ('permitted', 'public_domain')
                           AND d.status <> 'archived'
                           AND t.is_archived = false
                           AND (CAST(? AS uuid) IS NULL OR d.survey_template_id = CAST(? AS uuid))
                         ORDER BY score DESC, c.ordinal
                         LIMIT ?
                        """,
                (rs, rowNum) -> {
                    int ordinal = rs.getInt("ordinal");
                    Integer page = (Integer) rs.getObject("page");
                    String title = rs.getString("title");

                    return new KbSearchHitDto(
                            rs.getObject("doc_id", UUID.class),
                            rs.getObject("chunk_id", UUID.class),
                            title,
                            ordinal,
                            rs.getString("heading_path"),
                            page,
                            rs.getString("snippet"),
                            citation(title, ordinal, page),
                            rs.getDouble("score")
                    );
                },
                text,
                accountId,
                surveyId == null ? null : surveyId.toString(),
                surveyId == null ? null : surveyId.toString(),
                MAX_SEARCH_RESULTS
        );
    }

    /** Цитата собирается на сервере: номер чанка и страница не могут разойтись с чанком. */
    private String citation(String documentTitle, int ordinal, Integer page) {
        String suffix = page == null ? "" : ", с. " + page;
        return "[chunk " + documentTitle + "#" + ordinal + suffix + "]";
    }
}
