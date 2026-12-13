-- 26_kb_documents.sql
-- База знаний для RAG: документы, привязанные к опросу, и их канонические чанки.
--
-- Источник требований — docs/rag-agent-design.md (v3), §5.2 «канонические
-- чанки» и §9 «хранение» (DDL на строках 660–745). Здесь реализована та часть
-- спецификации, которая нужна движку документов; карточки методик
-- (methodology_cards), Q&A-пары (kb_qa), таблица маршрутов (route_map) и
-- лог ответов (answers) сюда НЕ входят: это этапы 1–3 спецификации (§12),
-- они появятся отдельными миграциями, когда появится код, который их читает.
--
-- Отличия от DDL спецификации — осознанные, постановка задачи v200 другая:
--
-- 1. Привязка. В спецификации документ привязан к версии методики
--    (methodology_version_id NOT NULL). В v200 пользователь просил привязать
--    документ к конкретному ОПРОСУ, поэтому обязательная привязка —
--    survey_template_id. Версия методики остаётся, но nullable: у живых
--    опросов surveys.survey_template_versions.methodology_version_id сейчас
--    NULL (оба демо-опроса), а черновик может не иметь версии вообще.
--    Методическая версия заполняется в момент загрузки, если у последней
--    версии опроса она есть; при перепубликации опроса документ остаётся
--    привязан к опросу, а не к устаревшей версии.
--
-- 2. survey_version_id — «снимок» версии опроса на момент загрузки
--    (ON DELETE SET NULL): по нему видно, из какой редакции опроса пришёл
--    документ, но удаление старой версии не уносит сам документ.
--
-- 3. «Индексация» документа без эмбеддингов. Спецификация различает
--    uploaded → chunked → indexed, где indexed = есть эмбеддинги и запись в
--    векторном хранилище. Эмбеддингов в v200 нет (ONNX/Qdrant удалены в
--    v171, см. application.properties), поэтому документ остаётся в статусе
--    'chunked', а поиск идёт лексически по tsvector. Статус 'indexed'
--    в CHECK оставлен для будущего этапа — менять схему тогда не понадобится.
--
-- 4. rights_status — FK на существующий справочник surveys.rights_statuses
--    (not_checked | permitted | public_domain | restricted | unknown).
--    Правило спецификации «не индексировать документ с rights_status не
--    permitted» реализовано в коде поиска: helper.kb_chunks остаётся
--    единственным хранилищем текста, а выдача фильтруется по правовому
--    статусу документа. Так документ можно загрузить и прочитать, но нельзя
--    выдать модели как источник, пока права не подтверждены.
--
-- 5. Разрешённые форматы — данные, а не константа в коде:
--    helper.kb_file_formats. Сервер проверяет загрузку по этой таблице, а
--    интерфейс рисует перечень ограничений из неё же (GET /api/kb/formats),
--    поэтому список в «Рабочем пространстве» не может разойтись с тем, что
--    реально принимает сервер.
--
-- Миграция идемпотентна: CREATE ... IF NOT EXISTS, ON CONFLICT DO NOTHING,
-- повторное применение ничего не меняет и не затирает настройки форматов,
-- которые администратор мог изменить.

BEGIN;

-- ---------------------------------------------------------------- форматы ---

CREATE TABLE IF NOT EXISTS helper.kb_file_formats (
    extension    text PRIMARY KEY,                         -- 'pdf', 'docx', 'txt', 'md'
    mime_type    text NOT NULL,                            -- канонический тип содержимого
    label        text NOT NULL,                            -- как формат назван в интерфейсе
    max_size_mb  integer NOT NULL CHECK (max_size_mb > 0),
    extractor    text NOT NULL CHECK (extractor IN ('pdf', 'docx', 'text')),
    note         text,                                     -- оговорка для списка ограничений
    is_active    boolean NOT NULL DEFAULT true,
    updated_at   timestamptz NOT NULL DEFAULT now()
);

COMMENT ON TABLE helper.kb_file_formats IS
    'Разрешённые форматы документов базы знаний: единственный источник и для проверки загрузки, и для списка ограничений в интерфейсе.';
COMMENT ON COLUMN helper.kb_file_formats.extractor IS
    'Какой разборщик применять: pdf (PDFBox), docx (Apache POI), text (UTF-8 как есть).';

INSERT INTO helper.kb_file_formats (extension, mime_type, label, max_size_mb, extractor, note) VALUES
    ('pdf',  'application/pdf',                                                     'PDF',  20, 'pdf',
     'Только PDF с текстовым слоем. Сканы и фотографии страниц не поддерживаются: OCR на сервере нет.'),
    ('docx', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', 'DOCX', 20, 'docx',
     'Word 2007 и новее. Старый формат .doc не поддерживается.'),
    ('txt',  'text/plain',                                                          'TXT',   5, 'text',
     'Обычный текст в UTF-8. Кодировки Windows-1251 не поддерживаются.'),
    ('md',   'text/markdown',                                                       'Markdown', 5, 'text',
     'Markdown в UTF-8: заголовки #, ##, ### становятся путём раздела.')
ON CONFLICT (extension) DO NOTHING;

-- --------------------------------------------------------------- документы ---

CREATE TABLE IF NOT EXISTS helper.kb_documents (
    id                     uuid PRIMARY KEY DEFAULT gen_random_uuid(),

    -- Привязка к опросу: главная связь (v200). Удаление опроса удаляет и
    -- документы — иначе они остаются сиротами без владельца и без смысла.
    survey_template_id     uuid NOT NULL REFERENCES surveys.survey_templates(id) ON DELETE CASCADE,
    survey_version_id      uuid REFERENCES surveys.survey_template_versions(id) ON DELETE SET NULL,
    methodology_version_id uuid REFERENCES surveys.survey_methodology_versions(id) ON DELETE SET NULL,

    title                  text NOT NULL,
    file_name              text NOT NULL,                  -- исходное имя файла: для отображения и цитат
    mime_type              text NOT NULL,
    extension              text NOT NULL REFERENCES helper.kb_file_formats(extension),
    size_bytes             bigint NOT NULL CHECK (size_bytes > 0),
    storage_key            text NOT NULL,                  -- имя файла в app.kb.dir: <sha256>.<ext>
    sha256                 text NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),

    rights_status          text NOT NULL DEFAULT 'not_checked' REFERENCES surveys.rights_statuses(code),
    language_code          text NOT NULL DEFAULT 'ru',
    source_url             text,

    status                 text NOT NULL DEFAULT 'uploaded'
                           CHECK (status IN ('uploaded', 'chunked', 'indexed', 'archived')),
    extract_note           text,                           -- чем закончился разбор (страниц, таблиц, оговорки)

    page_count             integer NOT NULL DEFAULT 0 CHECK (page_count >= 0),
    chunk_count            integer NOT NULL DEFAULT 0 CHECK (chunk_count >= 0),
    token_count            integer NOT NULL DEFAULT 0 CHECK (token_count >= 0),

    uploaded_by            uuid NOT NULL REFERENCES users.accounts(id) ON DELETE RESTRICT,
    uploaded_at            timestamptz NOT NULL DEFAULT now(),

    -- Один и тот же файл дважды к одному опросу не прикрепляется: повтор
    -- возвращает 409 с понятным текстом, а не две копии в выдаче поиска.
    UNIQUE (survey_template_id, sha256)
);

COMMENT ON TABLE helper.kb_documents IS
    'Документы базы знаний: файл, привязанный к опросу, с sha256, правовым статусом и счётчиками разбора.';
COMMENT ON COLUMN helper.kb_documents.storage_key IS
    'Имя файла в каталоге app.kb.dir; сам файл адресуется по содержимому (sha256), поэтому одинаковые вложения хранятся один раз.';
COMMENT ON COLUMN helper.kb_documents.rights_status IS
    'Правовой статус из surveys.rights_statuses. Документы со статусом не permitted не выдаются как источник поиска (правило §15 спецификации).';

CREATE INDEX IF NOT EXISTS idx_kb_documents_survey
    ON helper.kb_documents (survey_template_id, uploaded_at DESC);
CREATE INDEX IF NOT EXISTS idx_kb_documents_methodology
    ON helper.kb_documents (methodology_version_id);
CREATE INDEX IF NOT EXISTS idx_kb_documents_sha
    ON helper.kb_documents (sha256);

-- ------------------------------------------------------------------ чанки ---

CREATE TABLE IF NOT EXISTS helper.kb_chunks (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    doc_id       uuid NOT NULL REFERENCES helper.kb_documents(id) ON DELETE CASCADE,
    ordinal      integer NOT NULL CHECK (ordinal >= 1),    -- 1-based, как в цитате «#s3.2»
    heading_path text,                                     -- «Демо-методика → 3 Подсчёт → 3.2 Диапазоны»
    page         integer CHECK (page IS NULL OR page >= 1),
    text         text NOT NULL CHECK (btrim(text) <> ''),
    token_count  integer NOT NULL CHECK (token_count > 0),

    -- Лексический индекс: русская морфология из коробки, без внешних сервисов
    -- и без эмбеддингов. Выражение immutable (явный regconfig), поэтому
    -- GENERATED ... STORED допустим. heading_path входит в индекс, чтобы
    -- запрос «диапазоны» находил раздел, даже если слово только в заголовке.
    tsv          tsvector GENERATED ALWAYS AS (
                     to_tsvector('russian', coalesce(heading_path, '') || ' ' || text)
                 ) STORED,

    embedding       real[],                                -- этап 2 спецификации: пока всегда NULL
    embedding_model text,

    UNIQUE (doc_id, ordinal)
);

COMMENT ON TABLE helper.kb_chunks IS
    'Канонические чанки документа (docs/rag-agent-design.md §5.2): раздел + страница + текст, из которых строятся цитаты.';
COMMENT ON COLUMN helper.kb_chunks.heading_path IS
    'Путь раздела от корня документа: по нему строится провенанс цитаты и точный путь поиска.';

CREATE INDEX IF NOT EXISTS idx_kb_chunks_tsv ON helper.kb_chunks USING gin (tsv);
CREATE INDEX IF NOT EXISTS idx_kb_chunks_doc ON helper.kb_chunks (doc_id, ordinal);

COMMIT;
