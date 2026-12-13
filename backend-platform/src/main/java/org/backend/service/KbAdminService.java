package org.backend.service;

import org.backend.dto.KbAdminDocumentDetailDto;
import org.backend.dto.KbAdminDocumentDto;
import org.backend.dto.KbAdminStatsDto;
import org.backend.dto.KbChunkDto;
import org.backend.exception.ApiErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Серверный цикл проверки документов базы знаний ({@code /api/admin/kb}).
 *
 * Владелец опроса видит только свои документы ({@link KbDocumentService#list});
 * администратору нужен полный список по всем опросам, чтобы проверять права на
 * источник. Здесь — те же таблицы {@code helper.kb_documents} /
 * {@code helper.kb_chunks}, но без фильтра по владельцу. Роль {@code admin}
 * проверяется в контроллере через {@link SurveyAccessGuard#requireAdmin}.
 *
 * {@code approve} / {@code reject} меняют только {@code rights_status}:
 * {@code permitted} — документ попадает в выдачу, {@code restricted} —
 * выпадает. Причины отказа таблицы нет, поэтому {@code reason} не сохраняется,
 * а только пишется в лог.
 */
@Service
public class KbAdminService {

    private static final Logger log = LoggerFactory.getLogger(KbAdminService.class);

    private final JdbcTemplate jdbc;
    private final SurveyAuthorResolver authors;

    public KbAdminService(JdbcTemplate jdbc, SurveyAuthorResolver authors) {
        this.jdbc = jdbc;
        this.authors = authors;
    }

    /** Все документы по всем опросам, от новых к старым. */
    public List<KbAdminDocumentDto> list() {
        List<Row> rows = jdbc.query(
                DOCUMENT_SQL + " ORDER BY d.uploaded_at DESC",
                ROW_MAPPER
        );

        Map<UUID, String> names = authors.displayNames(uploaders(rows));

        List<KbAdminDocumentDto> result = new ArrayList<>(rows.size());
        for (Row row : rows) {
            result.add(row.toDto(names.getOrDefault(row.uploadedBy(), SurveyAuthorResolver.FALLBACK)));
        }
        return result;
    }

    /** Карточка документа с чанками; несуществующий — 404. */
    public KbAdminDocumentDetailDto find(UUID documentId) {
        KbAdminDocumentDto document = findDocument(documentId);

        List<KbChunkDto> chunks = jdbc.query("""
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

        return new KbAdminDocumentDetailDto(document, chunks);
    }

    /** Одобрить: {@code rights_status = permitted}. */
    public KbAdminDocumentDto approve(UUID documentId) {
        requireDocument(documentId);
        jdbc.update("UPDATE helper.kb_documents SET rights_status = 'permitted' WHERE id = ?", documentId);
        log.info("admin-kb: документ {} одобрен (rights_status=permitted)", documentId);
        return findDocument(documentId);
    }

    /** Вернуть: {@code rights_status = restricted}; причина пишется в лог. */
    public KbAdminDocumentDto reject(UUID documentId, String reason) {
        requireDocument(documentId);
        jdbc.update("UPDATE helper.kb_documents SET rights_status = 'restricted' WHERE id = ?", documentId);
        if (reason == null || reason.isBlank()) {
            log.info("admin-kb: документ {} отклонён (rights_status=restricted)", documentId);
        } else {
            log.info("admin-kb: документ {} отклонён (rights_status=restricted), причина: {}", documentId, reason);
        }
        return findDocument(documentId);
    }

    /** Счётчики для дашборда: всего, по правам, по статусу разбора. */
    public KbAdminStatsDto stats() {
        return jdbc.queryForObject("""
                        SELECT count(*) AS total,
                               count(*) FILTER (WHERE rights_status = 'not_checked') AS not_checked,
                               count(*) FILTER (WHERE rights_status = 'permitted') AS permitted,
                               count(*) FILTER (WHERE rights_status = 'restricted') AS restricted,
                               count(*) FILTER (WHERE rights_status = 'public_domain') AS public_domain,
                               count(*) FILTER (WHERE rights_status = 'unknown') AS unknown,
                               count(*) FILTER (WHERE status = 'uploaded') AS uploaded,
                               count(*) FILTER (WHERE status = 'chunked') AS chunked,
                               count(*) FILTER (WHERE status = 'indexed') AS indexed,
                               count(*) FILTER (WHERE status = 'archived') AS archived
                          FROM helper.kb_documents
                        """,
                (rs, rowNum) -> new KbAdminStatsDto(
                        rs.getInt("total"),
                        rs.getInt("not_checked"),
                        rs.getInt("permitted"),
                        rs.getInt("restricted"),
                        rs.getInt("public_domain"),
                        rs.getInt("unknown"),
                        rs.getInt("uploaded"),
                        rs.getInt("chunked"),
                        rs.getInt("indexed"),
                        rs.getInt("archived")
                )
        );
    }

    private KbAdminDocumentDto findDocument(UUID documentId) {
        List<Row> rows = jdbc.query(
                DOCUMENT_SQL + " WHERE d.id = ?",
                ROW_MAPPER,
                documentId
        );

        if (rows.isEmpty()) {
            throw ApiErrors.notFound(ApiErrors.DOCUMENT_NOT_FOUND);
        }

        Row row = rows.get(0);
        return row.toDto(authors.displayName(row.uploadedBy()));
    }

    private void requireDocument(UUID documentId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM helper.kb_documents WHERE id = ?",
                Integer.class,
                documentId
        );

        if (count == null || count == 0) {
            throw ApiErrors.notFound(ApiErrors.DOCUMENT_NOT_FOUND);
        }
    }

    private static List<UUID> uploaders(List<Row> rows) {
        List<UUID> ids = new ArrayList<>();
        for (Row row : rows) {
            if (row.uploadedBy() != null && !ids.contains(row.uploadedBy())) {
                ids.add(row.uploadedBy());
            }
        }
        return ids;
    }

    /** Поля {@code helper.kb_documents} для списка/карточки администратора. */
    private static final String DOCUMENT_SQL = """
                    SELECT d.id, d.survey_template_id, t.title AS survey_title, d.title, d.file_name,
                           d.size_bytes, d.rights_status, d.status, d.page_count, d.chunk_count,
                           d.token_count, d.mime_type, d.extension, d.uploaded_by, d.uploaded_at
                      FROM helper.kb_documents d
                      JOIN surveys.survey_templates t ON t.id = d.survey_template_id
            """;

    private record Row(
            UUID id,
            String title,
            String fileName,
            UUID surveyId,
            String surveyTitle,
            String rightsStatus,
            String status,
            long sizeBytes,
            int pageCount,
            int chunkCount,
            int tokenCount,
            String mimeType,
            String extension,
            UUID uploadedBy,
            OffsetDateTime uploadedAt
    ) {
        KbAdminDocumentDto toDto(String authorName) {
            return new KbAdminDocumentDto(
                    id, title, fileName, surveyId, surveyTitle, rightsStatus, status,
                    sizeBytes, pageCount, chunkCount, tokenCount, mimeType, extension,
                    uploadedBy, authorName, uploadedAt
            );
        }
    }

    private static final RowMapper<Row> ROW_MAPPER = (rs, rowNum) -> new Row(
            rs.getObject("id", UUID.class),
            rs.getString("title"),
            rs.getString("file_name"),
            rs.getObject("survey_template_id", UUID.class),
            rs.getString("survey_title"),
            rs.getString("rights_status"),
            rs.getString("status"),
            rs.getLong("size_bytes"),
            rs.getInt("page_count"),
            rs.getInt("chunk_count"),
            rs.getInt("token_count"),
            rs.getString("mime_type"),
            rs.getString("extension"),
            rs.getObject("uploaded_by", UUID.class),
            rs.getObject("uploaded_at", OffsetDateTime.class)
    );
}
