--
-- PostgreSQL database dump
--

-- Dumped from database version 18.4
-- Dumped by pg_dump version 18.4
--
-- Это снимок схемы БД после миграций 16-41: полная DDL-схема (таблицы,
-- представления, индексы, триггеры, функции), включая объекты миграций
-- 27-41 — карточку опроса, blind-индекс имени, автора ответа, скрытых и
-- «моих» пациентов врача, базу знаний, журнал панели супер-администратора,
-- адаптивные повторные прохождения, остановку опроса с уведомлениями,
-- значение repeat_type = review для плана таймлайна, связь прохождения с
-- блоком плана (survey_instances.plan_block_id) и схему ops с телеметрией
-- ошибок мобильного приложения (ops.telemetry_errors). Справочники сюда не
-- входят: их заливает db/reference_data.sql (см. db/README.md).
--
-- Снимок снят с базы, на которой уже применена миграция 41. Данных в нём
-- нет (--schema-only): bootstrap поднимает пустую, но стартопригодную базу —
-- ровно ту схему, которую проверяет SchemaVerifier при старте приложения.
--
-- Из вывода pg_dump намеренно убраны две вещи, чтобы файл применялся не
-- только на PostgreSQL 18:
--   * метакоманды psql 18 \restrict / \unrestrict — старый psql на них
--     падает;
--   * SET transaction_timeout = 0 — параметр появился только в PostgreSQL 17.
-- После этого синтаксис снимка совместим с PostgreSQL 12+ (generated-колонки
-- и default_table_access_method требуют 12). Фактически проверено на 18.4.
--
-- Пересоздать снимок (с теми же правками) — из базы, которая уже на
-- актуальной схеме:
--   pg_dump --schema-only --no-owner --no-privileges --no-tablespaces \
--       -d <база> -f db/schema_current.sql
-- а затем удалить строки \restrict, \unrestrict и SET transaction_timeout.
--
SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: helper; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA helper;


--
-- Name: ops; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA ops;


--
-- Name: SCHEMA ops; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON SCHEMA ops IS 'Операционные данные сервера, не медицинские и не пользовательские: телеметрия ошибок тестового мобильного приложения (миграция 41). Строки можно удалять по возрасту, они не участвуют в каскадах удаления аккаунта.';


--
-- Name: surveys; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA surveys;


--
-- Name: users; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA users;


--
-- Name: pgcrypto; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public;


--
-- Name: EXTENSION pgcrypto; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION pgcrypto IS 'cryptographic functions';


--
-- Name: assert_base_schema(); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.assert_base_schema() RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE missing text;
BEGIN
  SELECT string_agg(t, ', ') INTO missing
  FROM unnest(ARRAY[
    'users.users','users.accounts',
    'surveys.survey_categories','surveys.question_type_registry',
    'surveys.survey_methodologies','surveys.survey_methodology_versions',
    'surveys.survey_templates','surveys.survey_template_versions',
    'surveys.questions','surveys.survey_sections','surveys.survey_template_questions',
    'surveys.survey_flow_nodes','surveys.survey_question_options',
    'surveys.survey_transitions','surveys.survey_visibility_rules',
    'surveys.survey_scoring_profiles','surveys.survey_score_scales',
    'surveys.survey_score_scale_items','surveys.survey_option_scores',
    'surveys.survey_score_cutoffs','surveys.survey_assignments',
    'surveys.survey_assignment_schedules','surveys.survey_instances',
    'surveys.survey_instance_questions','surveys.answers',
    'surveys.survey_answer_option_selections','surveys.survey_instance_score_runs',
    'surveys.survey_instance_score_values','helper.conversations','helper.messages'
  ]) AS t
  WHERE to_regclass(t) IS NULL;
  IF missing IS NOT NULL THEN
    RAISE EXCEPTION 'Базовые таблицы не найдены: %. Выполните 00_preflight.sql и сверьте схему сервера.', missing;
  END IF;
END $$;


--
-- Name: assert_dict_values(regclass, text, regclass, text); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.assert_dict_values(p_table regclass, p_column text, p_dict regclass, p_dict_column text) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE bad text;
BEGIN
  EXECUTE format('SELECT string_agg(DISTINCT %I, '', '') FROM %s WHERE %I IS NOT NULL '
                 'AND %I NOT IN (SELECT %I FROM %s)',
                 p_column, p_table, p_column, p_column, p_dict_column, p_dict) INTO bad;
  IF bad IS NOT NULL THEN
    RAISE EXCEPTION 'В %.% значения вне справочника %: %. Добавьте их в справочник и повторите.',
                    p_table, p_column, p_dict, bad;
  END IF;
END $$;


--
-- Name: drop_checks_on(regclass, text); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.drop_checks_on(p_table regclass, p_column text) RETURNS integer
    LANGUAGE plpgsql
    AS $$
DECLARE r record; n integer := 0;
BEGIN
  FOR r IN SELECT conname FROM pg_constraint
           WHERE conrelid = p_table AND contype = 'c'
             AND pg_get_constraintdef(oid) ILIKE '%' || p_column || '%'
  LOOP
    EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', p_table, r.conname);
    n := n + 1;
  END LOOP;
  RETURN n;
END $$;


--
-- Name: ensure_fk(regclass, text, text, regclass, text); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.ensure_fk(p_table regclass, p_name text, p_column text, p_ref regclass, p_ref_column text) RETURNS void
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = p_table AND conname = p_name) THEN
    EXECUTE format('ALTER TABLE %s ADD CONSTRAINT %I FOREIGN KEY (%I) REFERENCES %s (%I) ON UPDATE CASCADE',
                   p_table, p_name, p_column, p_ref, p_ref_column);
  END IF;
END $$;


--
-- Name: fn_forbid_published_change(); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.fn_forbid_published_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF current_setting('healthdiary.allow_published_edit', true) = 'on' THEN
    RETURN NEW;
  END IF;
  IF OLD.status IN ('published','retired','legacy')
     AND coalesce(OLD.definition, '{}'::jsonb) <> '{}'::jsonb
     AND NEW.definition IS DISTINCT FROM OLD.definition THEN
    RAISE EXCEPTION 'Версия % опубликована (%). Содержательные изменения — только новой версией. '
                    'Разовый обход: SET healthdiary.allow_published_edit = ''on'';',
                    OLD.id, OLD.status;
  END IF;
  RETURN NEW;
END $$;


--
-- Name: fn_log_definition_change(); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.fn_log_definition_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE v_version uuid; v_row jsonb; v_old jsonb; v_entity uuid;
BEGIN
  IF TG_OP = 'DELETE' THEN
    v_row := to_jsonb(OLD); v_old := v_row;
  ELSIF TG_OP = 'UPDATE' THEN
    v_row := to_jsonb(NEW); v_old := to_jsonb(OLD);
  ELSE
    v_row := to_jsonb(NEW); v_old := '{}'::jsonb;
  END IF;

  IF TG_TABLE_NAME = 'survey_template_versions' THEN
    v_version := (v_row->>'id')::uuid;
  ELSIF v_row ? 'template_version_id' THEN
    v_version := (v_row->>'template_version_id')::uuid;
  ELSIF TG_TABLE_NAME = 'survey_score_cutoffs' THEN
    SELECT p.template_version_id INTO v_version
    FROM surveys.survey_scoring_profiles p
    WHERE p.id = (v_row->>'scoring_profile_id')::uuid;
  END IF;

  v_entity := (v_row->>'id')::uuid;
  INSERT INTO surveys.definition_changes
    (survey_template_version_id, entity_kind, entity_id, operation, diff)
  VALUES (
    v_version, TG_TABLE_NAME, v_entity, TG_OP,
    CASE WHEN TG_OP = 'UPDATE'
         THEN jsonb_build_object('before', v_old - 'definition', 'after', v_row - 'definition')
         ELSE jsonb_build_object('row', v_row - 'definition') END);
  RETURN NULL;
END $$;


--
-- Name: refresh_definition_digest(uuid); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.refresh_definition_digest(p_version uuid) RETURNS text
    LANGUAGE plpgsql
    AS $$
DECLARE
  v_new    text;
  v_digest text;
BEGIN
  v_new := encode(sha256(convert_to(
             coalesce((SELECT definition FROM surveys.survey_template_versions WHERE id = p_version),
                      '{}'::jsonb)::text, 'UTF8')), 'hex');

  UPDATE surveys.survey_template_versions v
     SET definition_digest = v_new,
         updated_at        = now()
   WHERE v.id = p_version
     AND v.definition_digest IS DISTINCT FROM v_new
  RETURNING v.definition_digest INTO v_digest;

  IF v_digest IS NULL THEN
    SELECT definition_digest INTO v_digest
    FROM surveys.survey_template_versions WHERE id = p_version;
  END IF;
  RETURN v_digest;
END $$;


--
-- Name: FUNCTION refresh_definition_digest(p_version uuid); Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON FUNCTION surveys.refresh_definition_digest(p_version uuid) IS 'Пересчитывает definition_digest. Импортёр вызывает после загрузки payload. Пишет в таблицу только при реальном изменении, чтобы не засорять журнал изменений.';


--
-- Name: sync_schedule_first_time(); Type: FUNCTION; Schema: surveys; Owner: -
--

CREATE FUNCTION surveys.sync_schedule_first_time() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE v_schedule uuid;
BEGIN
  IF TG_OP = 'DELETE' THEN v_schedule := OLD.schedule_id; ELSE v_schedule := NEW.schedule_id; END IF;
  UPDATE surveys.survey_assignment_schedules s
     SET time_of_day = (SELECT t.time_of_day
                        FROM surveys.survey_schedule_times t
                        WHERE t.schedule_id = v_schedule
                        ORDER BY t.order_number, t.time_of_day
                        LIMIT 1)
   WHERE s.id = v_schedule
     AND s.frequency_type = 'times';
  RETURN NULL;
END $$;


--
-- Name: FUNCTION sync_schedule_first_time(); Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON FUNCTION surveys.sync_schedule_first_time() IS 'Держит time_of_day равным первому времени из survey_schedule_times (режим times).';


SET default_table_access_method = heap;

--
-- Name: conversations; Type: TABLE; Schema: helper; Owner: -
--

CREATE TABLE helper.conversations (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    patient_id uuid NOT NULL,
    title text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    closed_at timestamp with time zone,
    is_legacy boolean DEFAULT false NOT NULL
);


--
-- Name: kb_chunks; Type: TABLE; Schema: helper; Owner: -
--

CREATE TABLE helper.kb_chunks (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    doc_id uuid NOT NULL,
    ordinal integer NOT NULL,
    heading_path text,
    page integer,
    text text NOT NULL,
    token_count integer NOT NULL,
    tsv tsvector GENERATED ALWAYS AS (to_tsvector('russian'::regconfig, ((COALESCE(heading_path, ''::text) || ' '::text) || text))) STORED,
    embedding real[],
    embedding_model text,
    CONSTRAINT kb_chunks_ordinal_check CHECK ((ordinal >= 1)),
    CONSTRAINT kb_chunks_page_check CHECK (((page IS NULL) OR (page >= 1))),
    CONSTRAINT kb_chunks_text_check CHECK ((btrim(text) <> ''::text)),
    CONSTRAINT kb_chunks_token_count_check CHECK ((token_count > 0))
);


--
-- Name: TABLE kb_chunks; Type: COMMENT; Schema: helper; Owner: -
--

COMMENT ON TABLE helper.kb_chunks IS 'Канонические чанки документа (docs/rag-agent-design.md §5.2): раздел + страница + текст, из которых строятся цитаты.';


--
-- Name: COLUMN kb_chunks.heading_path; Type: COMMENT; Schema: helper; Owner: -
--

COMMENT ON COLUMN helper.kb_chunks.heading_path IS 'Путь раздела от корня документа: по нему строится провенанс цитаты и точный путь поиска.';


--
-- Name: kb_documents; Type: TABLE; Schema: helper; Owner: -
--

CREATE TABLE helper.kb_documents (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    survey_template_id uuid NOT NULL,
    survey_version_id uuid,
    methodology_version_id uuid,
    title text NOT NULL,
    file_name text NOT NULL,
    mime_type text NOT NULL,
    extension text NOT NULL,
    size_bytes bigint NOT NULL,
    storage_key text NOT NULL,
    sha256 text NOT NULL,
    rights_status text DEFAULT 'not_checked'::text NOT NULL,
    language_code text DEFAULT 'ru'::text NOT NULL,
    source_url text,
    status text DEFAULT 'uploaded'::text NOT NULL,
    extract_note text,
    page_count integer DEFAULT 0 NOT NULL,
    chunk_count integer DEFAULT 0 NOT NULL,
    token_count integer DEFAULT 0 NOT NULL,
    uploaded_by uuid NOT NULL,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT kb_documents_chunk_count_check CHECK ((chunk_count >= 0)),
    CONSTRAINT kb_documents_page_count_check CHECK ((page_count >= 0)),
    CONSTRAINT kb_documents_sha256_check CHECK ((sha256 ~ '^[0-9a-f]{64}$'::text)),
    CONSTRAINT kb_documents_size_bytes_check CHECK ((size_bytes > 0)),
    CONSTRAINT kb_documents_status_check CHECK ((status = ANY (ARRAY['uploaded'::text, 'chunked'::text, 'indexed'::text, 'archived'::text]))),
    CONSTRAINT kb_documents_token_count_check CHECK ((token_count >= 0))
);


--
-- Name: TABLE kb_documents; Type: COMMENT; Schema: helper; Owner: -
--

COMMENT ON TABLE helper.kb_documents IS 'Документы базы знаний: файл, привязанный к опросу, с sha256, правовым статусом и счётчиками разбора.';


--
-- Name: COLUMN kb_documents.storage_key; Type: COMMENT; Schema: helper; Owner: -
--

COMMENT ON COLUMN helper.kb_documents.storage_key IS 'Имя файла в каталоге app.kb.dir; сам файл адресуется по содержимому (sha256), поэтому одинаковые вложения хранятся один раз.';


--
-- Name: COLUMN kb_documents.rights_status; Type: COMMENT; Schema: helper; Owner: -
--

COMMENT ON COLUMN helper.kb_documents.rights_status IS 'Правовой статус из surveys.rights_statuses. Документы со статусом не permitted не выдаются как источник поиска (правило §15 спецификации).';


--
-- Name: kb_file_formats; Type: TABLE; Schema: helper; Owner: -
--

CREATE TABLE helper.kb_file_formats (
    extension text NOT NULL,
    mime_type text NOT NULL,
    label text NOT NULL,
    max_size_mb integer NOT NULL,
    extractor text NOT NULL,
    note text,
    is_active boolean DEFAULT true NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT kb_file_formats_extractor_check CHECK ((extractor = ANY (ARRAY['pdf'::text, 'docx'::text, 'text'::text]))),
    CONSTRAINT kb_file_formats_max_size_mb_check CHECK ((max_size_mb > 0))
);


--
-- Name: TABLE kb_file_formats; Type: COMMENT; Schema: helper; Owner: -
--

COMMENT ON TABLE helper.kb_file_formats IS 'Разрешённые форматы документов базы знаний: единственный источник и для проверки загрузки, и для списка ограничений в интерфейсе.';


--
-- Name: COLUMN kb_file_formats.extractor; Type: COMMENT; Schema: helper; Owner: -
--

COMMENT ON COLUMN helper.kb_file_formats.extractor IS 'Какой разборщик применять: pdf (PDFBox), docx (Apache POI), text (UTF-8 как есть).';


--
-- Name: messages; Type: TABLE; Schema: helper; Owner: -
--

CREATE TABLE helper.messages (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    conversation_id uuid NOT NULL,
    user_id uuid NOT NULL,
    text text NOT NULL,
    sender text NOT NULL,
    time_creation timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT messages_sender_check CHECK ((sender = ANY (ARRAY['USER'::text, 'ASSISTANT'::text])))
);


--
-- Name: telemetry_errors; Type: TABLE; Schema: ops; Owner: -
--

CREATE TABLE ops.telemetry_errors (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    client_hash text,
    app_version text,
    version_code integer,
    platform text,
    os_version text,
    device text,
    kind text NOT NULL,
    error_type text,
    message text,
    stack text,
    occurred_at timestamp with time zone,
    breadcrumbs jsonb,
    ip_hash text,
    CONSTRAINT telemetry_errors_kind_check CHECK ((kind = ANY (ARRAY['crash'::text, 'error'::text, 'anr'::text, 'log'::text])))
);


--
-- Name: TABLE telemetry_errors; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON TABLE ops.telemetry_errors IS 'Анонимные отчёты об ошибках тестового мобильного приложения (POST /api/telemetry/errors): падения, ошибки, ANR и логи. PII вычищена сервером до записи, IP хранится только хэшем. Читает панель (GET /api/telemetry/errors, роль superadmin).';


--
-- Name: COLUMN telemetry_errors.id; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.id IS 'Идентификатор отчёта; возвращается клиенту в ответе 202 {"id": …}.';


--
-- Name: COLUMN telemetry_errors.received_at; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.received_at IS 'Когда отчёт принял сервер (now()). Лента панели читается по убыванию этой колонки.';


--
-- Name: COLUMN telemetry_errors.client_hash; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.client_hash IS 'Анонимный хэш установки из тела отчёта (clientId). Не телефон и не аккаунт: нужен только для группировки «одна установка — много падений».';


--
-- Name: COLUMN telemetry_errors.app_version; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.app_version IS 'Версия приложения из отчёта (например, 1.27).';


--
-- Name: COLUMN telemetry_errors.version_code; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.version_code IS 'versionCode сборки Android из отчёта; NULL, если приложение его не прислало.';


--
-- Name: COLUMN telemetry_errors.platform; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.platform IS 'Платформа устройства из отчёта (android, ios, …). Свободный текст: список платформ не ограничен CHECK.';


--
-- Name: COLUMN telemetry_errors.os_version; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.os_version IS 'Версия ОС из отчёта (например, 13, 17.2).';


--
-- Name: COLUMN telemetry_errors.device; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.device IS 'Модель устройства из отчёта (например, HUAWEI nova 11).';


--
-- Name: COLUMN telemetry_errors.kind; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.kind IS 'Вид записи: crash / error / anr / log (CHECK telemetry_errors_kind_check). Неизвестное значение отклоняется 400 ещё до INSERT.';


--
-- Name: COLUMN telemetry_errors.error_type; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.error_type IS 'Тип исключения или ошибки из отчёта (например, java.lang.NullPointerException).';


--
-- Name: COLUMN telemetry_errors.message; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.message IS 'Текст ошибки после маскировки email/токенов и обрезки до 2 КБ (TelemetrySanitizer).';


--
-- Name: COLUMN telemetry_errors.stack; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.stack IS 'Стек после маскировки email/токенов и обрезки до 16 КБ (TelemetrySanitizer).';


--
-- Name: COLUMN telemetry_errors.occurred_at; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.occurred_at IS 'Время события на устройстве из отчёта; сервер его не переписывает (часы клиента могут врать — сравнивать с received_at).';


--
-- Name: COLUMN telemetry_errors.breadcrumbs; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.breadcrumbs IS 'События перед ошибкой: jsonb-массив [{"at":…,"name":…,"detail":…}], не больше 100 записей по 200 символов (обрезка на сервере).';


--
-- Name: COLUMN telemetry_errors.ip_hash; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON COLUMN ops.telemetry_errors.ip_hash IS 'SHA-256 от адреса клиента с солью app.telemetry.ip-hash-salt. Сырой IP не хранится: хэш нужен, чтобы отличить поток от одного источника.';


--
-- Name: access_levels; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.access_levels (
    code text NOT NULL,
    display_name text NOT NULL,
    is_legacy boolean DEFAULT false NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE access_levels; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.access_levels IS 'Уровни доступа: public («Публичный») и closed («Закрытый»). all/assigned/link/private/organization/groups — legacy с v176: is_legacy = true, is_active = false, только чтение старых дампов.';


--
-- Name: answers; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.answers (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    instance_question_id uuid NOT NULL,
    template_question_id uuid NOT NULL,
    answer_kind text NOT NULL,
    value_text text,
    value_number numeric,
    value_boolean boolean,
    value_date date,
    value_jsonb jsonb,
    answered_at timestamp with time zone DEFAULT now() NOT NULL,
    client_id text,
    author_account_id uuid,
    source text,
    CONSTRAINT answers_answer_kind_check CHECK ((answer_kind = ANY (ARRAY['text'::text, 'number'::text, 'boolean'::text, 'date'::text, 'json'::text, 'single_choice'::text, 'multiple_choice'::text]))),
    CONSTRAINT answers_check CHECK ((((answer_kind = 'text'::text) AND (value_text IS NOT NULL)) OR ((answer_kind = 'number'::text) AND (value_number IS NOT NULL)) OR ((answer_kind = 'boolean'::text) AND (value_boolean IS NOT NULL)) OR ((answer_kind = 'date'::text) AND (value_date IS NOT NULL)) OR ((answer_kind = ANY (ARRAY['json'::text, 'single_choice'::text, 'multiple_choice'::text])) AND ((value_jsonb IS NOT NULL) OR (answer_kind = ANY (ARRAY['single_choice'::text, 'multiple_choice'::text]))))))
);


--
-- Name: COLUMN answers.author_account_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.answers.author_account_id IS 'users.accounts.id автора ответа (кто сохранил: аккаунт пациента или врача). NULL — автор неизвестен (старые строки). FK нет: удаление аккаунта не должно трогать ответы.';


--
-- Name: COLUMN answers.source; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.answers.source IS 'Кто сохранил ответ: patient | clinician. NULL — неизвестно (старые строки до миграции 29).';


--
-- Name: assignment_policies; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.assignment_policies (
    code text NOT NULL,
    display_name text NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE assignment_policies; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.assignment_policies IS 'Кому предназначен опрос (meta.assignment). Это не назначение пациенту — за него отвечает survey_assignments.';


--
-- Name: category_labels; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.category_labels (
    label text NOT NULL,
    category_code text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE category_labels; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.category_labels IS 'Конструктор присылает подписи (Неврология), а не коды. Подпись, которой нет здесь, сохраняется в survey_templates.category_label, а не подменяется другим кодом.';


--
-- Name: clinician_favorites; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.clinician_favorites (
    account_id uuid NOT NULL,
    template_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE clinician_favorites; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.clinician_favorites IS 'Избранные опросы врача: серверный список для быстрого назначения';


--
-- Name: clinician_patient_notes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.clinician_patient_notes (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    clinician_account_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    body_encrypted text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    next_visit_date date
);


--
-- Name: TABLE clinician_patient_notes; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.clinician_patient_notes IS 'Личные заметки врача по пациенту: видны только этому врачу, текст зашифрован.';


--
-- Name: COLUMN clinician_patient_notes.clinician_account_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.clinician_patient_notes.clinician_account_id IS 'Автор заметки: выборка и удаление всегда ограничены текущим врачом.';


--
-- Name: COLUMN clinician_patient_notes.body_encrypted; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.clinician_patient_notes.body_encrypted IS 'Текст заметки, шифротекст CryptoService; открытый текст в БД не хранится.';


--
-- Name: COLUMN clinician_patient_notes.next_visit_date; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.clinician_patient_notes.next_visit_date IS 'Ориентировочная дата следующего приёма, указанная в заметке: ISO-дата без времени, NULL — дата не указана.';


--
-- Name: clinician_patient_visits; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.clinician_patient_visits (
    clinician_account_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    next_visit_date date,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE clinician_patient_visits; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.clinician_patient_visits IS 'Дата следующего приёма у врача для пациента: одна строка на пару (врач, пациент).';


--
-- Name: COLUMN clinician_patient_visits.next_visit_date; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.clinician_patient_visits.next_visit_date IS 'Дата приёма без времени; NULL — приём не назначен.';


--
-- Name: clinician_survey_grants; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.clinician_survey_grants (
    account_id uuid NOT NULL,
    template_id uuid NOT NULL,
    granted_at timestamp with time zone DEFAULT now() NOT NULL,
    source_code_id uuid
);


--
-- Name: TABLE clinician_survey_grants; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.clinician_survey_grants IS 'Постоянный доступ врача к закрытому опросу, полученный вводом кода (код не расходуется)';


--
-- Name: COLUMN clinician_survey_grants.source_code_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.clinician_survey_grants.source_code_id IS 'Код, которым выдан доступ; удаление/отзыв кода доступ не отбирает';


--
-- Name: definition_changes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.definition_changes (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    survey_template_version_id uuid,
    entity_kind text NOT NULL,
    entity_id uuid,
    operation text NOT NULL,
    changed_at timestamp with time zone DEFAULT now() NOT NULL,
    changed_by uuid,
    diff jsonb DEFAULT '{}'::jsonb NOT NULL
);


--
-- Name: TABLE definition_changes; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.definition_changes IS 'История изменений конфигурации. Пишется триггерами; changed_by заполняет API через set_config.';


--
-- Name: edge_origins; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.edge_origins (
    code text NOT NULL,
    display_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE edge_origins; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.edge_origins IS 'authored — ребро нарисовал пользователь; generated — последовательность внутри раздела, пересчитывается конструктором (sectionGroupId / generatedSectionSequence).';


--
-- Name: formula_modes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.formula_modes (
    code text NOT NULL,
    display_name text NOT NULL,
    ui_code text,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE formula_modes; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.formula_modes IS 'Один справочник для formulaMode профиля и aggregation_method шкал. ui_code — значение из UI, включая weightedMean.';


--
-- Name: formula_refs; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.formula_refs (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    owner_kind text NOT NULL,
    owner_id uuid NOT NULL,
    question_code text NOT NULL,
    template_question_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE formula_refs; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.formula_refs IS 'Развёрнутые ссылки формулы. owner_kind=profile — итоговая формула, scale — формула субшкалы. question_code совпадает с суффиксом Q<N> и с survey_template_questions.question_code.';


--
-- Name: id_map; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.id_map (
    import_source_id uuid NOT NULL,
    entity text NOT NULL,
    source_ref text NOT NULL,
    target_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE id_map; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.id_map IS 'Целые ID конструктора не превращаются в UUID напрямую: связь хранится здесь. Для вопросов дополнительно сохраняется question_code = Q<id>, чтобы формулы Q1+Q2 оставались валидными.';


--
-- Name: import_sources; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.import_sources (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    kind text DEFAULT 'constructor-json'::text NOT NULL,
    source_ref text NOT NULL,
    format text DEFAULT 'healthdiary-survey'::text NOT NULL,
    format_version integer DEFAULT 1 NOT NULL,
    digest text NOT NULL,
    payload jsonb NOT NULL,
    survey_template_id uuid,
    imported_by uuid,
    imported_at timestamp with time zone DEFAULT now() NOT NULL,
    notes text
);


--
-- Name: TABLE import_sources; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.import_sources IS 'Журнал импортов. UNIQUE(kind,source_ref,digest) делает повторный импорт того же файла идемпотентным.';


--
-- Name: media_assets; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.media_assets (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    owner_kind text NOT NULL,
    owner_id uuid NOT NULL,
    mime_type text NOT NULL,
    byte_size bigint NOT NULL,
    sha256 text NOT NULL,
    storage_key text NOT NULL,
    alt_text text,
    width_px integer,
    height_px integer,
    uploaded_by uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT media_assets_byte_size_check CHECK ((byte_size > 0))
);


--
-- Name: TABLE media_assets; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.media_assets IS 'Файлы опросов. Один и тот же файл не дублируется (UNIQUE sha256). Содержимое лежит в объектном хранилище по storage_key, в БД только метаданные.';


--
-- Name: COLUMN media_assets.owner_kind; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.media_assets.owner_kind IS 'question — картинка вопроса; при импорте q.image выгружается сюда, в JSON остаётся ссылка.';


--
-- Name: COLUMN media_assets.storage_key; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.media_assets.storage_key IS 'Путь/ключ в файловом хранилище или URL CDN. Base64 в БД не хранить.';


--
-- Name: media_owner_kinds; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.media_owner_kinds (
    code text NOT NULL,
    display_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: missing_policies; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.missing_policies (
    code text NOT NULL,
    display_name text NOT NULL,
    ui_code text,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE missing_policies; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.missing_policies IS 'Политика пропусков. ui_code — как значение приходит в JSON: requireAll, ignore, zero.';


--
-- Name: question_type_aliases; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.question_type_aliases (
    constructor_code text NOT NULL,
    registry_code text NOT NULL,
    note text,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE question_type_aliases; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.question_type_aliases IS 'Импортёр переводит question.type по этой таблице. Новый тип = INSERT строки, DDL не нужен.';


--
-- Name: question_type_registry; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.question_type_registry (
    code text NOT NULL,
    display_name text NOT NULL,
    config_schema jsonb DEFAULT '{}'::jsonb NOT NULL,
    answer_schema jsonb DEFAULT '{}'::jsonb NOT NULL,
    lifecycle_status text DEFAULT 'active'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT question_type_registry_lifecycle_status_check CHECK ((lifecycle_status = ANY (ARRAY['active'::text, 'experimental'::text, 'deprecated'::text])))
);


--
-- Name: questions; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.questions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    text text NOT NULL,
    default_type_code text,
    category text DEFAULT 'other'::text NOT NULL,
    tags text[] DEFAULT '{}'::text[] NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: respondent_kinds; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.respondent_kinds (
    code text NOT NULL,
    display_name text NOT NULL,
    ui_code text,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE respondent_kinds; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.respondent_kinds IS 'Кто заполняет опрос. ui_code — значение meta.respondent из конструктора: patient, clinician, mixed.';


--
-- Name: COLUMN respondent_kinds.code; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.respondent_kinds.code IS 'Стабильный код БД. Совпадает с ui_code, чтобы импорт не требовал перекодирования.';


--
-- Name: COLUMN respondent_kinds.ui_code; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.respondent_kinds.ui_code IS 'Значение из meta.respondent. NULL — только для устаревших строк.';


--
-- Name: reverse_modes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.reverse_modes (
    code text NOT NULL,
    display_name text NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE reverse_modes; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.reverse_modes IS 'none, boolean, range, lookup, formula — из старой модели; per_option — обратный балл отдельного варианта.';


--
-- Name: rights_statuses; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.rights_statuses (
    code text NOT NULL,
    display_name text NOT NULL,
    ui_code text,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE rights_statuses; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.rights_statuses IS 'Статус прав на методику. Коды конструктора: unchecked, permitted, permission-needed, public-domain.';


--
-- Name: schedule_modes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.schedule_modes (
    code text NOT NULL,
    display_name text NOT NULL,
    is_legacy boolean DEFAULT false NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE schedule_modes; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.schedule_modes IS 'Режимы расписания. times — несколько времён в день (survey_schedule_times). weekdays — историческое значение БД.';


--
-- Name: scoring_modes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.scoring_modes (
    code text NOT NULL,
    display_name text NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE scoring_modes; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.scoring_modes IS 'Как считается балл вопроса: число из ответа, балл варианта, веса вариантов, формула.';


--
-- Name: survey_access_codes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_access_codes (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    survey_template_id uuid NOT NULL,
    code text NOT NULL,
    created_by_account_id uuid,
    expires_at timestamp with time zone,
    max_uses integer,
    used_count integer DEFAULT 0 NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT survey_access_codes_max_uses_check CHECK (((max_uses IS NULL) OR (max_uses > 0))),
    CONSTRAINT survey_access_codes_used_count_check CHECK ((used_count >= 0))
);


--
-- Name: survey_answer_option_selections; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_answer_option_selections (
    answer_id uuid NOT NULL,
    template_question_id uuid NOT NULL,
    option_id uuid NOT NULL,
    order_number integer DEFAULT 0 NOT NULL
);


--
-- Name: survey_assignment_schedules; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_assignment_schedules (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    assignment_id uuid NOT NULL,
    frequency_type text NOT NULL,
    time_of_day time without time zone,
    timezone_name text DEFAULT 'UTC'::text NOT NULL,
    weekdays smallint[],
    month_day smallint,
    custom_config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL,
    CONSTRAINT survey_assignment_schedules_month_day_check CHECK (((month_day IS NULL) OR ((month_day >= 1) AND (month_day <= 31)))),
    CONSTRAINT survey_assignment_schedules_weekdays_check CHECK (((weekdays IS NULL) OR (weekdays <@ ARRAY[(1)::smallint, (2)::smallint, (3)::smallint, (4)::smallint, (5)::smallint, (6)::smallint, (7)::smallint])))
);


--
-- Name: COLUMN survey_assignment_schedules.frequency_type; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_assignment_schedules.frequency_type IS 'Режим расписания: daily, weekly, monthly, times, custom (плюс историческое weekdays). CHECK заменяется FK на schedule_modes в части 13.';


--
-- Name: COLUMN survey_assignment_schedules.time_of_day; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_assignment_schedules.time_of_day IS 'Основное время. Для режима times — первое из survey_schedule_times (обратная совместимость).';


--
-- Name: COLUMN survey_assignment_schedules.weekdays; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_assignment_schedules.weekdays IS 'Дни недели 1–7 (ISO, понедельник = 1). Конструктор присылает 0–6 (Пн = 0): +1 при импорте, не путать с JS getDay(), где воскресенье = 0.';


--
-- Name: COLUMN survey_assignment_schedules.custom_config_jsonb; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_assignment_schedules.custom_config_jsonb IS 'Свободный текст расписания (schedule.custom) и прочие настройки режима custom.';


--
-- Name: survey_assignments; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_assignments (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    patient_id uuid NOT NULL,
    survey_template_id uuid NOT NULL,
    assigned_by_account_id uuid,
    version_policy text DEFAULT 'latest_published'::text NOT NULL,
    pinned_version_id uuid,
    starts_at timestamp with time zone,
    ends_at timestamp with time zone,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_at timestamp with time zone,
    CONSTRAINT survey_assignments_check CHECK ((((version_policy = 'pinned'::text) AND (pinned_version_id IS NOT NULL)) OR ((version_policy = 'latest_published'::text) AND (pinned_version_id IS NULL)))),
    CONSTRAINT survey_assignments_check1 CHECK (((ends_at IS NULL) OR (starts_at IS NULL) OR (ends_at >= starts_at))),
    CONSTRAINT survey_assignments_version_policy_check CHECK ((version_policy = ANY (ARRAY['pinned'::text, 'latest_published'::text])))
);


--
-- Name: COLUMN survey_assignments.ended_at; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_assignments.ended_at IS 'Когда назначение фактически прекращено (остановка опроса врачом или отказ пациента), серверное now(). NULL — назначение ещё не прекращалось. Отличие от ends_at: ends_at — плановая дата окончания, заданная врачом; ended_at — факт. Гасится вместе с is_active = false и не перезаписывается повторно (coalesce).';


--
-- Name: survey_categories; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_categories (
    code text NOT NULL,
    display_name text NOT NULL,
    description text,
    is_active boolean DEFAULT true NOT NULL
);


--
-- Name: survey_flow_nodes; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_flow_nodes (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_version_id uuid NOT NULL,
    node_type text NOT NULL,
    routing_mode text DEFAULT 'none'::text NOT NULL,
    node_config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT survey_flow_nodes_node_type_check CHECK ((node_type = ANY (ARRAY['start'::text, 'question'::text, 'section'::text, 'end'::text]))),
    CONSTRAINT survey_flow_nodes_routing_mode_check CHECK ((routing_mode = ANY (ARRAY['none'::text, 'default'::text, 'by_option'::text, 'conditions'::text])))
);


--
-- Name: survey_instance_questions; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_instance_questions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    instance_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    template_question_id uuid NOT NULL,
    occurrence_number integer DEFAULT 1 NOT NULL,
    order_number integer NOT NULL,
    question_text_snapshot text NOT NULL,
    question_type_snapshot text NOT NULL,
    question_config_snapshot jsonb DEFAULT '{}'::jsonb NOT NULL,
    displayed_at timestamp with time zone,
    display_status text DEFAULT 'unknown'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT survey_instance_questions_display_status_check CHECK ((display_status = ANY (ARRAY['shown'::text, 'answered'::text, 'skipped'::text, 'not_reached'::text, 'unknown'::text]))),
    CONSTRAINT survey_instance_questions_occurrence_number_check CHECK ((occurrence_number > 0))
);


--
-- Name: survey_instance_score_runs; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_instance_score_runs (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    instance_id uuid NOT NULL,
    scoring_profile_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    engine_version text NOT NULL,
    status text NOT NULL,
    input_digest text,
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    completed_at timestamp with time zone,
    error_jsonb jsonb,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT survey_instance_score_runs_check CHECK (((completed_at IS NULL) OR (completed_at >= started_at))),
    CONSTRAINT survey_instance_score_runs_status_check CHECK ((status = ANY (ARRAY['queued'::text, 'completed'::text, 'failed'::text])))
);


--
-- Name: survey_instance_score_values; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_instance_score_values (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    score_run_id uuid NOT NULL,
    scoring_profile_id uuid NOT NULL,
    score_scale_id uuid NOT NULL,
    numeric_value numeric,
    interpretation_code text,
    interpretation_snapshot jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: survey_instances; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_instances (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    user_id uuid NOT NULL,
    template_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    assignment_id uuid,
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    completed_at timestamp with time zone,
    status text DEFAULT 'active'::text NOT NULL,
    historical_fidelity_status text DEFAULT 'complete'::text NOT NULL,
    questions_total integer DEFAULT 0 NOT NULL,
    questions_answered integer DEFAULT 0 NOT NULL,
    repeat_type text DEFAULT 'full'::text NOT NULL,
    plan_block_id text,
    CONSTRAINT survey_instances_check CHECK (((completed_at IS NULL) OR (completed_at >= started_at))),
    CONSTRAINT survey_instances_check1 CHECK (((questions_answered <= questions_total) OR (questions_total = 0))),
    CONSTRAINT survey_instances_historical_fidelity_status_check CHECK ((historical_fidelity_status = ANY (ARRAY['complete'::text, 'partial'::text, 'reconstructed'::text, 'unknown'::text]))),
    CONSTRAINT survey_instances_questions_answered_check CHECK ((questions_answered >= 0)),
    CONSTRAINT survey_instances_questions_total_check CHECK ((questions_total >= 0)),
    CONSTRAINT survey_instances_repeat_type_check CHECK ((repeat_type = ANY (ARRAY['full'::text, 'focused'::text, 'review'::text]))),
    CONSTRAINT survey_instances_status_check CHECK ((status = ANY (ARRAY['active'::text, 'partial'::text, 'completed'::text, 'abandoned'::text])))
);


--
-- Name: COLUMN survey_instances.repeat_type; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_instances.repeat_type IS 'Тип прохождения: full — полный набор вопросов (значение по умолчанию, все строки до миграции 35); focused — короткий набор «слабых» вопросов адаптивного режима; review — обзорное прохождение по блоку kind=review плана таймлайна (v256). Прохождение «на приёме» у врача всегда full. По full ищется «последнее полное прохождение», а план таймлайна (definition.meta.repeatPlan) смотрит на последнее завершённое любого типа (CHECK survey_instances_repeat_type_check).';


--
-- Name: COLUMN survey_instances.plan_block_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_instances.plan_block_id IS 'id блока плана таймлайна (definition.meta.repeatPlan.blocks[i].id), по дню которого создано прохождение (v257). NULL — плана нет, блок дня не найден или прохождение создано «на приёме» у врача. По этой колонке блок периода с sourceTestId находит последнее завершённое прохождение тест-блока и берёт из него ответы.';


--
-- Name: patient_notifications; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.patient_notifications (
    id bigint NOT NULL,
    patient_id uuid NOT NULL,
    survey_template_id uuid,
    kind text NOT NULL,
    title text NOT NULL,
    body text NOT NULL,
    reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    read_at timestamp with time zone,
    CONSTRAINT patient_notifications_kind_check CHECK ((kind = ANY (ARRAY['survey_archived'::text])))
);


--
-- Name: TABLE patient_notifications; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.patient_notifications IS 'Уведомления пациенту (лента пациента, GET /api/notifications): строка — готовый к показу текст, клиент его не собирает. Сейчас создаются остановкой опроса врачом (kind = survey_archived).';


--
-- Name: COLUMN patient_notifications.patient_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.patient_id IS 'Адресат — users.users.id. ON DELETE CASCADE: уведомление не переживает пациента.';


--
-- Name: COLUMN patient_notifications.survey_template_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.survey_template_id IS 'Опрос, о котором уведомление. ON DELETE SET NULL: жёсткое удаление шаблона из панели не должно упираться во внешний ключ, а уведомление остаётся с текстом.';


--
-- Name: COLUMN patient_notifications.kind; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.kind IS 'Вид уведомления; пока единственный — survey_archived (CHECK patient_notifications_kind_check). Словарь-таблица не заводится: набор видов растёт из кода.';


--
-- Name: COLUMN patient_notifications.title; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.title IS 'Заголовок для показа как есть (по-русски), например «Опрос остановлен».';


--
-- Name: COLUMN patient_notifications.body; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.body IS 'Тело для показа как есть: «Врач остановил прохождение опроса «<название>». Причина: <reason>».';


--
-- Name: COLUMN patient_notifications.reason; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.reason IS 'Причина остановки на момент уведомления (снимок текста врача).';


--
-- Name: COLUMN patient_notifications.created_at; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.created_at IS 'Когда уведомление создано (серверное now()); лента читается по убыванию.';


--
-- Name: COLUMN patient_notifications.read_at; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.patient_notifications.read_at IS 'Когда пациент прочитал; NULL — непрочитано. Отметка идемпотентна: повторное POST /api/notifications/{id}/read не перезаписывает время первого прочтения.';


--
-- Name: patient_notifications_id_seq; Type: SEQUENCE; Schema: surveys; Owner: -
--

CREATE SEQUENCE surveys.patient_notifications_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: patient_notifications_id_seq; Type: SEQUENCE OWNED BY; Schema: surveys; Owner: -
--

ALTER SEQUENCE surveys.patient_notifications_id_seq OWNED BY surveys.patient_notifications.id;


--
-- Name: survey_methodologies; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_methodologies (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code text NOT NULL,
    official_name text NOT NULL,
    publisher_or_author text,
    official_url text,
    notes text,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: survey_methodology_versions; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_methodology_versions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    methodology_id uuid NOT NULL,
    version_label text NOT NULL,
    language_code text NOT NULL,
    official_source_url text,
    scoring_guide_version text,
    rights_status text DEFAULT 'not_checked'::text NOT NULL,
    verification_status text DEFAULT 'unverified'::text NOT NULL,
    notes text,
    CONSTRAINT survey_methodology_versions_verification_status_check CHECK ((verification_status = ANY (ARRAY['unverified'::text, 'technically_checked'::text, 'clinically_reviewed'::text])))
);


--
-- Name: survey_option_scores; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_option_scores (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    score_scale_item_id uuid NOT NULL,
    template_question_id uuid NOT NULL,
    option_id uuid NOT NULL,
    numeric_value numeric,
    config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL
);


--
-- Name: COLUMN survey_option_scores.numeric_value; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_option_scores.numeric_value IS 'Балл варианта. NULL — балл не задан (движок конструктора считает это ошибкой конфигурации), 0 — заданный нулевой балл.';


--
-- Name: survey_templates; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_templates (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    title text NOT NULL,
    description text,
    category_code text DEFAULT 'other'::text,
    icon text,
    access_level text DEFAULT 'closed'::text NOT NULL,
    created_by_account_id uuid,
    is_archived boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    tags text[] DEFAULT ARRAY[]::text[] NOT NULL,
    instruction text,
    category_label text,
    assignment_policy text,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL,
    respondent_code text DEFAULT 'patient'::text NOT NULL,
    public_id integer NOT NULL,
    repeat_mode text DEFAULT 'standard'::text NOT NULL,
    repeat_cycle_days integer DEFAULT 7 NOT NULL,
    repeat_low_score_percent integer DEFAULT 50 NOT NULL,
    archived_at timestamp with time zone,
    archive_reason text,
    archived_by_account_id uuid,
    repeat_low_score_absolute integer,
    CONSTRAINT survey_templates_access_level_check CHECK ((access_level = ANY (ARRAY['public'::text, 'closed'::text]))),
    CONSTRAINT survey_templates_repeat_cycle_days_check CHECK (((repeat_cycle_days >= 1) AND (repeat_cycle_days <= 365))),
    CONSTRAINT survey_templates_repeat_low_score_absolute_check CHECK (((repeat_low_score_absolute IS NULL) OR ((repeat_low_score_absolute >= 0) AND (repeat_low_score_absolute <= 1000)))),
    CONSTRAINT survey_templates_repeat_low_score_percent_check CHECK (((repeat_low_score_percent >= 1) AND (repeat_low_score_percent <= 100))),
    CONSTRAINT survey_templates_repeat_mode_check CHECK ((repeat_mode = ANY (ARRAY['standard'::text, 'adaptive'::text])))
);


--
-- Name: COLUMN survey_templates.tags; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.tags IS 'meta.tags из конструктора. Раньше места не было: tags были только у questions.';


--
-- Name: COLUMN survey_templates.assignment_policy; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.assignment_policy IS 'meta.assignment. FK на surveys.assignment_policies ставится в части 12.';


--
-- Name: COLUMN survey_templates.respondent_code; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.respondent_code IS 'Текущее значение meta.respondent. По умолчанию patient — как у старых опросов.';


--
-- Name: COLUMN survey_templates.public_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.public_id IS 'Публичный 6-значный ID опроса (111111…): не меняется, ищется точным совпадением';


--
-- Name: COLUMN survey_templates.repeat_mode; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.repeat_mode IS 'Режим повторных прохождений: standard — каждое прохождение полное (поведение до миграции 35); adaptive — после полного прохождения следующие короткие, только по «слабым» вопросам, а раз в repeat_cycle_days — снова полное (CHECK survey_templates_repeat_mode_check).';


--
-- Name: COLUMN survey_templates.repeat_cycle_days; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.repeat_cycle_days IS 'Через сколько дней после последнего завершённого полного прохождения повторять полное прохождение в режиме adaptive (1..365, по умолчанию 7). Считается от completed_at (или started_at, если completed_at пуст) последнего прохождения с repeat_type = ''full''.';


--
-- Name: COLUMN survey_templates.repeat_low_score_percent; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.repeat_low_score_percent IS 'Порог «низкого» балла в процентах от максимума вопроса (1..100, по умолчанию 50). Вопрос попадает в короткое прохождение, если его балл в последнем полном прохождении СТРОГО ниже порога. Вопрос без настроенной шкалы/балла слабым не считается.';


--
-- Name: COLUMN survey_templates.repeat_low_score_absolute; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.repeat_low_score_absolute IS 'Порог «низкого» балла в абсолютных единицах шкалы вопроса (0..1000) или NULL. NULL (по умолчанию) — режим процентов: действует repeat_low_score_percent. Число — вопрос попадает в короткое прохождение, если его абсолютный балл в последнем полном прохождении (без деления на максимум) СТРОГО меньше порога; процент при этом игнорируется. Вопрос без настроенной шкалы/балла слабым не считается (CHECK survey_templates_repeat_low_score_absolute_check).';


--
-- Name: COLUMN survey_templates.archived_at; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.archived_at IS 'Когда врач остановил (архивировал) опрос — серверное now(). NULL у шаблонов, архивированных до миграции 37: выдумывать дату нельзя.';


--
-- Name: COLUMN survey_templates.archive_reason; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.archive_reason IS 'Причина остановки опроса — текст врача. В API обязателен (минимум 3 символа, длиннее 500 обрезается сервером), поэтому CHECK длины здесь нет: колонка хранит то, что реально показали пациенту в уведомлении.';


--
-- Name: COLUMN survey_templates.archived_by_account_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_templates.archived_by_account_id IS 'Кто остановил опрос: users.accounts.id врача. ON DELETE SET NULL, как у created_by_account_id: удаление аккаунта не отменяет остановку и не блокирует жёсткое удаление пользователя из панели.';


--
-- Name: survey_public_id_seq; Type: SEQUENCE; Schema: surveys; Owner: -
--

CREATE SEQUENCE surveys.survey_public_id_seq
    AS integer
    START WITH 111111
    INCREMENT BY 1
    MINVALUE 111111
    NO MAXVALUE
    CACHE 1;


--
-- Name: survey_public_id_seq; Type: SEQUENCE OWNED BY; Schema: surveys; Owner: -
--

ALTER SEQUENCE surveys.survey_public_id_seq OWNED BY surveys.survey_templates.public_id;


--
-- Name: SEQUENCE survey_public_id_seq; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON SEQUENCE surveys.survey_public_id_seq IS 'Публичные ID опросов: первый = 111111. После 999999 нумерация продолжается 7 знаками.';


--
-- Name: survey_question_options; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_question_options (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_question_id uuid NOT NULL,
    option_code text NOT NULL,
    label text NOT NULL,
    stored_value text,
    order_number integer DEFAULT 0 NOT NULL,
    is_other boolean DEFAULT false NOT NULL,
    is_exclusive boolean DEFAULT false NOT NULL,
    is_none_of_the_above boolean DEFAULT false NOT NULL,
    value_jsonb jsonb,
    config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    is_hidden boolean DEFAULT false NOT NULL,
    visibility_rule jsonb,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL
);


--
-- Name: COLUMN survey_question_options.is_hidden; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_question_options.is_hidden IS 'optionHidden[i]: вариант не показывается по умолчанию.';


--
-- Name: COLUMN survey_question_options.visibility_rule; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_question_options.visibility_rule IS 'optionVisibility[i]: {question_code, operator, value}. операторы: eq, neq, contains, gt, gte, lt, lte.';


--
-- Name: COLUMN survey_question_options.extra; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_question_options.extra IS 'Неизвестные поля варианта (stored_value/config_jsonb остаются как были).';


--
-- Name: survey_question_scoring; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_question_scoring (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    scoring_profile_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    template_question_id uuid NOT NULL,
    scoring_mode text DEFAULT 'per_option_weights'::text NOT NULL,
    question_weight numeric DEFAULT 1 NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    reverse_mode text DEFAULT 'none'::text NOT NULL,
    reverse_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    bounds jsonb DEFAULT '{}'::jsonb NOT NULL,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT survey_question_scoring_question_weight_check CHECK ((question_weight >= (0)::numeric))
);


--
-- Name: TABLE survey_question_scoring; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.survey_question_scoring IS 'Одна строка на вопрос в конкретном профиле подсчёта. Веса вариантов — в survey_option_scores, здесь коэффициент вопроса, включение в подсчёт и правила reverse.';


--
-- Name: COLUMN survey_question_scoring.question_weight; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_question_scoring.question_weight IS 'scoreWeight вопроса. Применяется только в режиме weighted / weighted_mean.';


--
-- Name: COLUMN survey_question_scoring.is_enabled; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_question_scoring.is_enabled IS 'scoringEnabled === false — вопрос исключён из подсчёта.';


--
-- Name: COLUMN survey_question_scoring.reverse_mode; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_question_scoring.reverse_mode IS 'per_option — optionReverse[i] (min+max-балл внутри вопроса); range — reverseScore.';


--
-- Name: COLUMN survey_question_scoring.bounds; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_question_scoring.bounds IS 'Допустимый диапазон ответа: {"min":0,"max":10}. Для number пустые границы остаются NULL.';


--
-- Name: survey_schedule_times; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_schedule_times (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    schedule_id uuid NOT NULL,
    time_of_day time without time zone NOT NULL,
    order_number integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE survey_schedule_times; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON TABLE surveys.survey_schedule_times IS 'Времена для режима times. Порядок — order_number; дубли времени запрещены.';


--
-- Name: survey_score_cutoffs; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_score_cutoffs (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    score_scale_id uuid NOT NULL,
    scoring_profile_id uuid NOT NULL,
    code text NOT NULL,
    label text NOT NULL,
    lower_bound numeric,
    upper_bound numeric,
    interpretation_text text,
    severity_code text,
    priority integer DEFAULT 100 NOT NULL,
    config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    CONSTRAINT survey_score_cutoffs_check CHECK (((lower_bound IS NULL) OR (upper_bound IS NULL) OR (lower_bound <= upper_bound)))
);


--
-- Name: COLUMN survey_score_cutoffs.lower_bound; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_score_cutoffs.lower_bound IS 'NULL = «от минус бесконечности». В конструкторе граница задаётся пустой строкой — это NULL, а не 0.';


--
-- Name: COLUMN survey_score_cutoffs.upper_bound; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_score_cutoffs.upper_bound IS 'NULL = «до плюс бесконечности».';


--
-- Name: survey_score_scale_items; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_score_scale_items (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    score_scale_id uuid NOT NULL,
    scoring_profile_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    template_question_id uuid NOT NULL,
    item_code text NOT NULL,
    scoring_mode text NOT NULL,
    question_weight numeric DEFAULT 1 NOT NULL,
    reverse_method text DEFAULT 'none'::text NOT NULL,
    reverse_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    order_number integer DEFAULT 0 NOT NULL,
    config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    CONSTRAINT survey_score_scale_items_question_weight_check CHECK ((question_weight >= (0)::numeric))
);


--
-- Name: survey_score_scales; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_score_scales (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    scoring_profile_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    scale_type text NOT NULL,
    parent_scale_id uuid,
    aggregation_method text NOT NULL,
    formula_jsonb jsonb,
    min_value numeric,
    max_value numeric,
    unit text,
    order_number integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    weight numeric DEFAULT 1 NOT NULL,
    normalization jsonb DEFAULT '{}'::jsonb NOT NULL,
    formula_text text,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL,
    CONSTRAINT survey_score_scales_check CHECK (((parent_scale_id IS NULL) OR (parent_scale_id <> id))),
    CONSTRAINT survey_score_scales_check1 CHECK (((min_value IS NULL) OR (max_value IS NULL) OR (min_value <= max_value))),
    CONSTRAINT survey_score_scales_scale_type_check CHECK ((scale_type = ANY (ARRAY['total'::text, 'subscale'::text, 'domain'::text]))),
    CONSTRAINT survey_score_scales_weight_nonneg CHECK ((weight >= (0)::numeric))
);


--
-- Name: COLUMN survey_score_scales.weight; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_score_scales.weight IS 'scales[].weight: итог субшкалы = raw * weight. В прежней схеме колонки не было.';


--
-- Name: COLUMN survey_score_scales.normalization; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_score_scales.normalization IS 'Нормировка конкретной субшкалы, если задана отдельно от профиля.';


--
-- Name: survey_scoring_profiles; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_scoring_profiles (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_version_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    engine_code text NOT NULL,
    engine_version text NOT NULL,
    missing_policy text DEFAULT 'require_all'::text NOT NULL,
    config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    is_default boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    formula_mode text,
    formula_text text,
    normalization jsonb DEFAULT '{"enabled": false}'::jsonb NOT NULL,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL
);


--
-- Name: COLUMN survey_scoring_profiles.is_enabled; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_scoring_profiles.is_enabled IS 'scoring.enabled. false — подсчёт выключен, настройки сохраняются.';


--
-- Name: COLUMN survey_scoring_profiles.formula_mode; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_scoring_profiles.formula_mode IS 'scoring.formulaMode: sum, weighted, mean, weighted_mean, custom. FK на formula_modes — часть 13.';


--
-- Name: COLUMN survey_scoring_profiles.formula_text; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_scoring_profiles.formula_text IS 'Текст пользовательской формулы как в конструкторе: Q1 + Q2*0.5. Ссылки Q<N> разрешаются по question_code.';


--
-- Name: COLUMN survey_scoring_profiles.normalization; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_scoring_profiles.normalization IS '{"enabled":bool,"rawMin":n,"rawMax":n,"targetMin":n,"targetMax":n}. В прежней схеме отсутствовала.';


--
-- Name: survey_sections; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_sections (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_version_id uuid NOT NULL,
    title text NOT NULL,
    description text,
    order_number integer DEFAULT 0 NOT NULL,
    config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    flow_node_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: survey_template_questions; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_template_questions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_version_id uuid NOT NULL,
    source_question_id uuid,
    section_id uuid,
    question_code text NOT NULL,
    question_text_snapshot text NOT NULL,
    question_type_code text NOT NULL,
    order_number integer DEFAULT 0 NOT NULL,
    config_jsonb jsonb DEFAULT '{}'::jsonb NOT NULL,
    flow_node_id uuid,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    is_required boolean DEFAULT false NOT NULL,
    instruction text,
    display_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL,
    image_media_id uuid
);


--
-- Name: COLUMN survey_template_questions.is_required; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_questions.is_required IS '«Обязательный вопрос» из панели настроек.';


--
-- Name: COLUMN survey_template_questions.instruction; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_questions.instruction IS 'Пояснение к вопросу (q.instruction).';


--
-- Name: COLUMN survey_template_questions.display_config; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_questions.display_config IS 'Презентация: scalePresentation, scaleStep, scaleLowLabel/HighLabel, numberStep, numberUnit, x, y. В аналитике не участвует, нужна для точного round-trip.';


--
-- Name: COLUMN survey_template_questions.extra; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_questions.extra IS 'Семантические поля, для которых ещё нет колонки. Сохраняются без потерь.';


--
-- Name: COLUMN survey_template_questions.image_media_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_questions.image_media_id IS 'Картинка вопроса. Пусто, если q.image отсутствует.';


--
-- Name: survey_template_versions; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_template_versions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    survey_template_id uuid NOT NULL,
    version_number integer NOT NULL,
    title text NOT NULL,
    description text,
    category_code text DEFAULT 'other'::text,
    language_code text DEFAULT 'ru'::text NOT NULL,
    status text DEFAULT 'draft'::text NOT NULL,
    schema_version integer DEFAULT 1 NOT NULL,
    scoring_engine_code text,
    scoring_engine_version text,
    methodology_version_id uuid,
    created_by_account_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    published_at timestamp with time zone,
    definition jsonb DEFAULT '{}'::jsonb NOT NULL,
    definition_schema integer DEFAULT 1 NOT NULL,
    definition_digest text,
    source_format text,
    source_format_version integer,
    source_import_id uuid,
    normalized_at timestamp with time zone,
    instruction text,
    category_label text,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    respondent_code text DEFAULT 'patient'::text NOT NULL,
    CONSTRAINT survey_template_versions_schema_version_check CHECK ((schema_version > 0)),
    CONSTRAINT survey_template_versions_status_check CHECK ((status = ANY (ARRAY['draft'::text, 'published'::text, 'retired'::text, 'legacy'::text]))),
    CONSTRAINT survey_template_versions_version_number_check CHECK ((version_number > 0))
);


--
-- Name: COLUMN survey_template_versions.definition; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_versions.definition IS 'Полный объект survey из JSON конструктора (meta, sections, questions, rules). Источник истины при round-trip.';


--
-- Name: COLUMN survey_template_versions.definition_schema; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_versions.definition_schema IS 'Версия JSON-схемы payload. Миграции внутри JSON делает код, не DDL.';


--
-- Name: COLUMN survey_template_versions.definition_digest; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_versions.definition_digest IS 'sha256 канонического definition. Позволяет понять, что определение не изменилось.';


--
-- Name: COLUMN survey_template_versions.normalized_at; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_versions.normalized_at IS 'Когда проекции (questions/options/transitions/scoring) были синхронизированы с definition.';


--
-- Name: COLUMN survey_template_versions.category_label; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_versions.category_label IS 'Подпись категории как её прислал конструктор, если её нет в category_labels.';


--
-- Name: COLUMN survey_template_versions.respondent_code; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_template_versions.respondent_code IS 'Значение meta.respondent на момент версии; синхронизируется импортёром вместе с definition.';


--
-- Name: survey_transitions; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_transitions (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_version_id uuid NOT NULL,
    from_node_id uuid NOT NULL,
    to_node_id uuid NOT NULL,
    trigger_type text NOT NULL,
    source_question_item_id uuid,
    source_option_id uuid,
    condition_jsonb jsonb,
    priority integer DEFAULT 100 NOT NULL,
    is_default boolean DEFAULT false NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    origin text DEFAULT 'authored'::text NOT NULL,
    group_ref text,
    is_general_exit boolean DEFAULT false NOT NULL,
    condition_branch_true boolean,
    extra jsonb DEFAULT '{}'::jsonb NOT NULL,
    CONSTRAINT survey_transitions_check CHECK ((((trigger_type = 'option_selected'::text) AND (source_question_item_id IS NOT NULL) AND (source_option_id IS NOT NULL)) OR ((trigger_type <> 'option_selected'::text) AND (source_question_item_id IS NULL) AND (source_option_id IS NULL)))),
    CONSTRAINT survey_transitions_check1 CHECK (((trigger_type <> 'condition'::text) OR (condition_jsonb IS NOT NULL))),
    CONSTRAINT survey_transitions_trigger_type_check CHECK ((trigger_type = ANY (ARRAY['always'::text, 'option_selected'::text, 'condition'::text])))
);


--
-- Name: COLUMN survey_transitions.origin; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_transitions.origin IS 'generated-рёбра нельзя импортировать как authored: реимпорт удвоил бы граф.';


--
-- Name: COLUMN survey_transitions.group_ref; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_transitions.group_ref IS 'sectionGroupId конструктора. Служебный, но нужен для пересборки группы.';


--
-- Name: COLUMN survey_transitions.is_general_exit; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_transitions.is_general_exit IS 'isFromTop: общий выход вопроса, а не выход конкретного варианта.';


--
-- Name: COLUMN survey_transitions.condition_branch_true; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.survey_transitions.condition_branch_true IS 'Для kind=condition: true — ветка «условие выполнено», false — «иначе», NULL — обычное ребро.';


--
-- Name: survey_visibility_rules; Type: TABLE; Schema: surveys; Owner: -
--

CREATE TABLE surveys.survey_visibility_rules (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_version_id uuid NOT NULL,
    target_node_id uuid NOT NULL,
    effect text NOT NULL,
    condition_jsonb jsonb NOT NULL,
    missing_policy text DEFAULT 'hide_target'::text NOT NULL,
    priority integer DEFAULT 100 NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT survey_visibility_rules_effect_check CHECK ((effect = ANY (ARRAY['show_when_true'::text, 'hide_when_true'::text]))),
    CONSTRAINT survey_visibility_rules_missing_policy_check CHECK ((missing_policy = ANY (ARRAY['hide_target'::text, 'show_target'::text, 'treat_as_false'::text, 'error'::text])))
);


--
-- Name: v_broken_formula_refs; Type: VIEW; Schema: surveys; Owner: -
--

CREATE VIEW surveys.v_broken_formula_refs AS
 SELECT f.owner_kind,
    f.owner_id,
    f.question_code,
    f.template_version_id
   FROM (surveys.formula_refs f
     LEFT JOIN surveys.survey_template_questions q ON (((q.template_version_id = f.template_version_id) AND (q.question_code = f.question_code))))
  WHERE (q.id IS NULL);


--
-- Name: v_import_overview; Type: VIEW; Schema: surveys; Owner: -
--

CREATE VIEW surveys.v_import_overview AS
 SELECT i.id AS import_source_id,
    i.kind,
    i.source_ref,
    i.format_version,
    i.digest,
    i.imported_at,
    i.survey_template_id,
    t.title AS template_title,
    ( SELECT count(*) AS count
           FROM surveys.id_map m
          WHERE ((m.import_source_id = i.id) AND (m.entity = 'question'::text))) AS mapped_questions,
    ( SELECT count(*) AS count
           FROM surveys.id_map m
          WHERE ((m.import_source_id = i.id) AND (m.entity = 'section'::text))) AS mapped_sections,
    ( SELECT count(*) AS count
           FROM surveys.id_map m
          WHERE ((m.import_source_id = i.id) AND (m.entity = 'rule'::text))) AS mapped_rules
   FROM (surveys.import_sources i
     LEFT JOIN surveys.survey_templates t ON ((t.id = i.survey_template_id)));


--
-- Name: v_question_scoring; Type: VIEW; Schema: surveys; Owner: -
--

CREATE VIEW surveys.v_question_scoring AS
 SELECT qs.scoring_profile_id,
    qs.template_version_id,
    qs.template_question_id,
    q.question_code,
    q.question_type_code,
    qs.scoring_mode,
    qs.question_weight,
    qs.is_enabled,
    qs.reverse_mode,
    qs.bounds,
    count(DISTINCT os.option_id) FILTER (WHERE (os.numeric_value IS NOT NULL)) AS options_with_score,
    count(DISTINCT os.option_id) FILTER (WHERE (os.numeric_value = (0)::numeric)) AS options_zero_score,
        CASE
            WHEN (count(DISTINCT os.option_id) FILTER (WHERE (os.numeric_value IS NOT NULL)) = 0) THEN 'weights_not_set'::text
            ELSE 'ok'::text
        END AS weights_status
   FROM (((surveys.survey_question_scoring qs
     JOIN surveys.survey_template_questions q ON ((q.id = qs.template_question_id)))
     LEFT JOIN surveys.survey_score_scale_items si ON (((si.scoring_profile_id = qs.scoring_profile_id) AND (si.template_question_id = qs.template_question_id))))
     LEFT JOIN surveys.survey_option_scores os ON ((os.score_scale_item_id = si.id)))
  GROUP BY qs.scoring_profile_id, qs.template_version_id, qs.template_question_id, q.question_code, q.question_type_code, qs.scoring_mode, qs.question_weight, qs.is_enabled, qs.reverse_mode, qs.bounds;


--
-- Name: v_schedule_full; Type: VIEW; Schema: surveys; Owner: -
--

CREATE VIEW surveys.v_schedule_full AS
 SELECT id AS schedule_id,
    assignment_id,
    frequency_type,
    time_of_day,
    timezone_name,
    weekdays,
    month_day,
    custom_config_jsonb,
    is_active,
    COALESCE(( SELECT array_agg(t.time_of_day ORDER BY t.order_number, t.time_of_day) AS array_agg
           FROM surveys.survey_schedule_times t
          WHERE (t.schedule_id = s.id)), ARRAY[]::time without time zone[]) AS times
   FROM surveys.survey_assignment_schedules s;


--
-- Name: v_survey_card; Type: VIEW; Schema: surveys; Owner: -
--

CREATE VIEW surveys.v_survey_card AS
 SELECT t.id AS template_id,
    t.public_id,
    t.title,
    t.description,
    COALESCE(t.category_label, t.category_code) AS category,
    t.access_level,
    t.created_by_account_id,
    t.is_archived,
    v.id AS version_id,
    v.version_number,
    v.respondent_code,
    (( SELECT count(*) AS count
           FROM surveys.survey_template_questions q
          WHERE (q.template_version_id = v.id)))::integer AS questions_count
   FROM (surveys.survey_templates t
     LEFT JOIN LATERAL ( SELECT vv.id,
            vv.version_number,
            vv.respondent_code
           FROM surveys.survey_template_versions vv
          WHERE ((vv.survey_template_id = t.id) AND (vv.status = 'published'::text))
          ORDER BY vv.version_number DESC
         LIMIT 1) v ON (true));


--
-- Name: VIEW v_survey_card; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON VIEW surveys.v_survey_card IS 'Карточка опроса: шаблон + последняя опубликованная версия + число вопросов. Одна строка на шаблон (version_id NULL — опубликованной версии нет).';


--
-- Name: COLUMN v_survey_card.version_id; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.v_survey_card.version_id IS 'Последняя опубликованная версия: status = published, ORDER BY version_number DESC. NULL — версия не опубликована.';


--
-- Name: COLUMN v_survey_card.questions_count; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON COLUMN surveys.v_survey_card.questions_count IS 'Число вопросов выбранной версии (count(*) без фильтра is_active); 0, если версии нет.';


--
-- Name: v_unknown_question_types; Type: VIEW; Schema: surveys; Owner: -
--

CREATE VIEW surveys.v_unknown_question_types AS
 SELECT DISTINCT q.question_type_code
   FROM (surveys.survey_template_questions q
     LEFT JOIN surveys.question_type_aliases a ON ((a.constructor_code = q.question_type_code)))
  WHERE ((a.constructor_code IS NULL) AND (NOT (EXISTS ( SELECT 1
           FROM surveys.question_type_registry r
          WHERE (r.code = q.question_type_code)))));


--
-- Name: v_version_readiness; Type: VIEW; Schema: surveys; Owner: -
--

CREATE VIEW surveys.v_version_readiness AS
 SELECT id AS version_id,
    survey_template_id,
    version_number,
    status,
    definition_schema,
    ((definition IS NOT NULL) AND (definition <> '{}'::jsonb)) AS has_payload,
    definition_digest,
    (normalized_at IS NOT NULL) AS projections_synced,
    ( SELECT count(*) AS count
           FROM surveys.survey_template_questions q
          WHERE (q.template_version_id = v.id)) AS questions,
    ( SELECT count(*) AS count
           FROM surveys.survey_template_questions q
          WHERE ((q.template_version_id = v.id) AND q.is_required)) AS required_questions,
    ( SELECT count(*) AS count
           FROM (surveys.survey_question_options o
             JOIN surveys.survey_template_questions q ON ((q.id = o.template_question_id)))
          WHERE (q.template_version_id = v.id)) AS options,
    ( SELECT count(*) AS count
           FROM surveys.survey_transitions t
          WHERE ((t.template_version_id = v.id) AND (t.origin = 'generated'::text))) AS generated_edges,
    ( SELECT count(*) AS count
           FROM surveys.survey_question_scoring sc
          WHERE ((sc.template_version_id = v.id) AND sc.is_enabled)) AS scoring_rows,
    ( SELECT count(*) AS count
           FROM surveys.formula_refs f
          WHERE (f.template_version_id = v.id)) AS formula_refs,
    ( SELECT count(*) AS count
           FROM surveys.survey_template_questions q
          WHERE ((q.template_version_id = v.id) AND (q.image_media_id IS NOT NULL))) AS questions_with_image
   FROM surveys.survey_template_versions v;


--
-- Name: account_patient_links; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.account_patient_links (
    account_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    relationship_code text DEFAULT 'self'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: account_roles; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.account_roles (
    account_id uuid NOT NULL,
    role_code text NOT NULL,
    granted_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT account_roles_role_code_check CHECK ((role_code = ANY (ARRAY['patient'::text, 'clinician'::text, 'survey_architect'::text, 'analytics_viewer'::text, 'admin'::text, 'superadmin'::text])))
);


--
-- Name: CONSTRAINT account_roles_role_code_check ON account_roles; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON CONSTRAINT account_roles_role_code_check ON users.account_roles IS 'Допустимые роли аккаунта: patient, clinician, survey_architect, analytics_viewer, admin, superadmin (панель супер-администратора, миграция 34).';


--
-- Name: accounts; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.accounts (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    identity_provider text NOT NULL,
    external_subject text NOT NULL,
    email text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    disabled_at timestamp with time zone,
    email_hash text
);


--
-- Name: admin_audit_log; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.admin_audit_log (
    id bigint NOT NULL,
    actor_account_id uuid,
    action text NOT NULL,
    target_user_id uuid,
    target_account_id uuid,
    target_role text,
    details jsonb,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE admin_audit_log; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON TABLE users.admin_audit_log IS 'Журнал действий супер-администратора: вход в панель, жёсткое удаление пациента/врача. Пишет приложение (SuperAdminService), запись переживает удаление цели.';


--
-- Name: COLUMN admin_audit_log.id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.id IS 'Порядковый номер записи (bigserial): даёт стабильный порядок записей с одинаковым created_at.';


--
-- Name: COLUMN admin_audit_log.actor_account_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.actor_account_id IS 'Кто выполнил действие: users.accounts.id супер-администратора. ON DELETE SET NULL — удаление администратора не отменяет удаление его учётки и не стирает журнал; email на момент действия лежит в details.actorEmail.';


--
-- Name: COLUMN admin_audit_log.action; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.action IS 'Что сделано: delete_patient / delete_doctor / delete_account / login. Свободный текст (CHECK нет осознанно): набор действий панели будет расти.';


--
-- Name: COLUMN admin_audit_log.target_user_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.target_user_id IS 'users.users.id цели (строка пациента врача/пациента). FK нет: цель удаляется этой же операцией, которую журнал и фиксирует.';


--
-- Name: COLUMN admin_audit_log.target_account_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.target_account_id IS 'users.accounts.id цели. FK нет по той же причине: запись обязана переживать удаление аккаунта.';


--
-- Name: COLUMN admin_audit_log.target_role; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.target_role IS 'Роль цели на момент действия (clinician / survey_architect / patient / …): после удаления по account_roles её уже не восстановить.';


--
-- Name: COLUMN admin_audit_log.details; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.details IS 'Краткая сводка действия (JSON): email и имя цели, число удалённых шаблонов и файлов, actorEmail администратора.';


--
-- Name: COLUMN admin_audit_log.created_at; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.admin_audit_log.created_at IS 'Когда действие произошло (серверное время, now()). Лента читается по убыванию.';


--
-- Name: admin_audit_log_id_seq; Type: SEQUENCE; Schema: users; Owner: -
--

CREATE SEQUENCE users.admin_audit_log_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: admin_audit_log_id_seq; Type: SEQUENCE OWNED BY; Schema: users; Owner: -
--

ALTER SEQUENCE users.admin_audit_log_id_seq OWNED BY users.admin_audit_log.id;


--
-- Name: clinician_hidden_patients; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.clinician_hidden_patients (
    clinician_account_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    hidden_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE clinician_hidden_patients; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON TABLE users.clinician_hidden_patients IS 'Скрытые врачом пациенты: личная настройка списка кабинета. Скрытие не отбирает доступ — прохождения, ответы и заметки остаются, другой врач видит пациента.';


--
-- Name: COLUMN clinician_hidden_patients.clinician_account_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_hidden_patients.clinician_account_id IS 'users.accounts.id врача, скрывшего пациента; удаление аккаунта убирает и скрытия (ON DELETE CASCADE).';


--
-- Name: COLUMN clinician_hidden_patients.patient_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_hidden_patients.patient_id IS 'users.users.id пациента; FK на patients-таблицу users.users, удаление пациента убирает скрытие.';


--
-- Name: COLUMN clinician_hidden_patients.hidden_at; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_hidden_patients.hidden_at IS 'Когда пациент скрыт: время последнего скрытия (при повторном POST строка не меняется).';


--
-- Name: clinician_history; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.clinician_history (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    clinician_account_id uuid NOT NULL,
    patient_id uuid,
    event_type text NOT NULL,
    details jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT clinician_history_event_type_check CHECK ((event_type = ANY (ARRAY['patient_added'::text, 'patient_removed'::text, 'patient_restored'::text, 'note_added'::text, 'survey_completed'::text, 'survey_removed'::text, 'patient_requested'::text, 'patient_accepted'::text, 'patient_declined'::text, 'patient_unlinked'::text])))
);


--
-- Name: TABLE clinician_history; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON TABLE users.clinician_history IS 'Лента событий кабинета врача: запрос пациенту и его ответ (подтвердил/отклонил/убрал врача), пациент добавлен/убран/восстановлен, добавлена заметка, пройден опрос, пациент отменил опрос. Событие переживает пациента (patient_id → NULL), имя фиксируется в details.displayName.';


--
-- Name: COLUMN clinician_history.clinician_account_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_history.clinician_account_id IS 'Чей кабинет: users.accounts.id врача; удаление аккаунта удаляет его ленту (ON DELETE CASCADE).';


--
-- Name: COLUMN clinician_history.patient_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_history.patient_id IS 'О ком событие; NULL — пациент удалён из базы, имя берётся из details.displayName.';


--
-- Name: COLUMN clinician_history.event_type; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_history.event_type IS 'patient_added | patient_removed | patient_restored | note_added | survey_completed | survey_removed | patient_requested | patient_accepted | patient_declined | patient_unlinked (CHECK clinician_history_event_type_check).';


--
-- Name: COLUMN clinician_history.details; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_history.details IS 'Краткое описание события (JSON): displayName, текст заметки или название опроса, связанные id. Показывается в ленте без дополнительных запросов.';


--
-- Name: COLUMN clinician_history.created_at; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_history.created_at IS 'Когда событие произошло (серверное время); лента читается по убыванию.';


--
-- Name: clinician_patients; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.clinician_patients (
    clinician_account_id uuid NOT NULL,
    patient_id uuid NOT NULL,
    added_at timestamp with time zone DEFAULT now() NOT NULL,
    status text DEFAULT 'accepted'::text NOT NULL,
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    responded_at timestamp with time zone,
    requested_by_account_id uuid,
    CONSTRAINT clinician_patients_status_check CHECK ((status = ANY (ARRAY['pending'::text, 'accepted'::text, 'declined'::text])))
);


--
-- Name: TABLE clinician_patients; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON TABLE users.clinician_patients IS 'Связь «врач + пациент» с согласием пациента: status pending → accepted/declined. В «Моих пациентах» и в аналитике кабинета участвуют только accepted. Строка не удаляется при отказе: она хранит историю запроса, повторный запрос меняет статус на pending.';


--
-- Name: COLUMN clinician_patients.clinician_account_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.clinician_account_id IS 'users.accounts.id врача; удаление аккаунта убирает и его список «мои» (ON DELETE CASCADE).';


--
-- Name: COLUMN clinician_patients.patient_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.patient_id IS 'users.users.id пациента (прохождения, ответы, профиль живут в users.users); удаление пациента убирает строку.';


--
-- Name: COLUMN clinician_patients.added_at; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.added_at IS 'Когда врач впервые добавил пациента (дата первого запроса); повторный запрос после отказа её не меняет — дата отказа/ответа в responded_at.';


--
-- Name: COLUMN clinician_patients.status; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.status IS 'Состояние связи: pending (врач отправил запрос, пациент не ответил) | accepted (пациент подтвердил, врач видит данные) | declined (пациент отклонил или убрал врача). CHECK clinician_patients_status_check. DEFAULT accepted — для строк, вставленных SQL-ом в обход API; API всегда пишет статус явно.';


--
-- Name: COLUMN clinician_patients.id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.id IS 'Публичный id запроса (requestId): по нему пациент подтверждает или отклоняет запрос. Не меняется при повторной отправке — это одна и та же связь.';


--
-- Name: COLUMN clinician_patients.requested_at; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.requested_at IS 'Когда врач отправил запрос. У строк до миграции 44 равно added_at.';


--
-- Name: COLUMN clinician_patients.responded_at; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.responded_at IS 'Когда пациент ответил на запрос (подтвердил или отклонил); NULL — ответа ещё нет. «Пациент у врача с …» = coalesce(responded_at, added_at).';


--
-- Name: COLUMN clinician_patients.requested_by_account_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.clinician_patients.requested_by_account_id IS 'users.accounts.id того, кто отправил запрос (сейчас всегда аккаунт врача); NULL — запрос создан до миграции 44 и не заполнен.';


--
-- Name: credentials; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.credentials (
    account_id uuid NOT NULL,
    password_hash text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: doctor_profiles; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.doctor_profiles (
    account_id uuid NOT NULL,
    first_name_encrypted text,
    last_name_encrypted text,
    profession_encrypted text,
    position_encrypted text,
    workplace_encrypted text,
    city_encrypted text,
    email_encrypted text,
    phone_encrypted text,
    bio_encrypted text,
    photo_encrypted text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE doctor_profiles; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON TABLE users.doctor_profiles IS 'Профиль врача (creatorProfile конструктора): одна строка на аккаунт; текстовые поля и фото зашифрованы AES-256-GCM.';


--
-- Name: COLUMN doctor_profiles.account_id; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.doctor_profiles.account_id IS 'Аккаунт врача; профиль удаляется вместе с аккаунтом (ON DELETE CASCADE).';


--
-- Name: COLUMN doctor_profiles.first_name_encrypted; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.doctor_profiles.first_name_encrypted IS 'Имя врача, шифротекст CryptoService (keyId:base64(iv):base64(ct)).';


--
-- Name: COLUMN doctor_profiles.photo_encrypted; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.doctor_profiles.photo_encrypted IS 'Фото врача: base64 data URL внутри шифротекста, как photo_base64 у пациента.';


--
-- Name: COLUMN doctor_profiles.updated_at; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.doctor_profiles.updated_at IS 'Версия профиля: updatedAt в ответе API, строго возрастает при каждом PUT.';


--
-- Name: patient_diseases; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.patient_diseases (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    patient_id uuid NOT NULL,
    disease text NOT NULL
);


--
-- Name: patient_medications; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.patient_medications (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    patient_id uuid NOT NULL,
    name text NOT NULL,
    dosage text,
    frequency text
);


--
-- Name: patient_profiles; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.patient_profiles (
    patient_id uuid NOT NULL,
    age text,
    place_of_inhabit text,
    allergies text,
    health_notes text,
    photo_base64 text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: sessions; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.sessions (
    token_hash text CONSTRAINT sessions_token_not_null NOT NULL,
    account_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL
);


--
-- Name: COLUMN sessions.token_hash; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.sessions.token_hash IS 'SHA-256 от Bearer-токена, hex (64 символа); сам токен не хранится';


--
-- Name: users; Type: TABLE; Schema: users; Owner: -
--

CREATE TABLE users.users (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    name text NOT NULL,
    surname text NOT NULL,
    birthday date,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    name_hash text,
    surname_hash text
);


--
-- Name: COLUMN users.name_hash; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.users.name_hash IS 'Blind index (§2.6): HMAC-SHA256 от нормализованного имени (trim + lower + схлопнутые пробелы), ключ app.crypto.email-hash-key. NULL — имя пустое/неизвестно или backfill не выполнен.';


--
-- Name: COLUMN users.surname_hash; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON COLUMN users.users.surname_hash IS 'Blind index (§2.6): HMAC-SHA256 от нормализованной фамилии (trim + lower + схлопнутые пробелы), ключ app.crypto.email-hash-key. NULL — фамилия пустая/неизвестна или backfill не выполнен.';


--
-- Name: survey_templates public_id; Type: DEFAULT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates ALTER COLUMN public_id SET DEFAULT nextval('surveys.survey_public_id_seq'::regclass);


--
-- Name: admin_audit_log id; Type: DEFAULT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.admin_audit_log ALTER COLUMN id SET DEFAULT nextval('users.admin_audit_log_id_seq'::regclass);


--
-- Name: patient_notifications id; Type: DEFAULT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.patient_notifications ALTER COLUMN id SET DEFAULT nextval('surveys.patient_notifications_id_seq'::regclass);


--
-- Name: conversations conversations_pkey; Type: CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.conversations
    ADD CONSTRAINT conversations_pkey PRIMARY KEY (id);


--
-- Name: kb_chunks kb_chunks_doc_id_ordinal_key; Type: CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_chunks
    ADD CONSTRAINT kb_chunks_doc_id_ordinal_key UNIQUE (doc_id, ordinal);


--
-- Name: kb_chunks kb_chunks_pkey; Type: CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_chunks
    ADD CONSTRAINT kb_chunks_pkey PRIMARY KEY (id);


--
-- Name: kb_documents kb_documents_pkey; Type: CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_pkey PRIMARY KEY (id);


--
-- Name: kb_documents kb_documents_survey_template_id_sha256_key; Type: CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_survey_template_id_sha256_key UNIQUE (survey_template_id, sha256);


--
-- Name: kb_file_formats kb_file_formats_pkey; Type: CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_file_formats
    ADD CONSTRAINT kb_file_formats_pkey PRIMARY KEY (extension);


--
-- Name: messages messages_pkey; Type: CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.messages
    ADD CONSTRAINT messages_pkey PRIMARY KEY (id);


--
-- Name: telemetry_errors telemetry_errors_pkey; Type: CONSTRAINT; Schema: ops; Owner: -
--

ALTER TABLE ONLY ops.telemetry_errors
    ADD CONSTRAINT telemetry_errors_pkey PRIMARY KEY (id);


--
-- Name: access_levels access_levels_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.access_levels
    ADD CONSTRAINT access_levels_pkey PRIMARY KEY (code);


--
-- Name: answers answers_id_template_question_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.answers
    ADD CONSTRAINT answers_id_template_question_id_key UNIQUE (id, template_question_id);


--
-- Name: answers answers_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.answers
    ADD CONSTRAINT answers_pkey PRIMARY KEY (id);


--
-- Name: assignment_policies assignment_policies_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.assignment_policies
    ADD CONSTRAINT assignment_policies_pkey PRIMARY KEY (code);


--
-- Name: category_labels category_labels_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.category_labels
    ADD CONSTRAINT category_labels_pkey PRIMARY KEY (label);


--
-- Name: clinician_favorites clinician_favorites_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_favorites
    ADD CONSTRAINT clinician_favorites_pkey PRIMARY KEY (account_id, template_id);


--
-- Name: clinician_patient_notes clinician_patient_notes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_patient_notes
    ADD CONSTRAINT clinician_patient_notes_pkey PRIMARY KEY (id);


--
-- Name: clinician_patient_visits clinician_patient_visits_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_patient_visits
    ADD CONSTRAINT clinician_patient_visits_pkey PRIMARY KEY (clinician_account_id, patient_id);


--
-- Name: clinician_survey_grants clinician_survey_grants_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_survey_grants
    ADD CONSTRAINT clinician_survey_grants_pkey PRIMARY KEY (account_id, template_id);


--
-- Name: definition_changes definition_changes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.definition_changes
    ADD CONSTRAINT definition_changes_pkey PRIMARY KEY (id);


--
-- Name: edge_origins edge_origins_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.edge_origins
    ADD CONSTRAINT edge_origins_pkey PRIMARY KEY (code);


--
-- Name: formula_modes formula_modes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.formula_modes
    ADD CONSTRAINT formula_modes_pkey PRIMARY KEY (code);


--
-- Name: formula_modes formula_modes_ui_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.formula_modes
    ADD CONSTRAINT formula_modes_ui_code_key UNIQUE (ui_code);


--
-- Name: formula_refs formula_refs_owner_kind_owner_id_question_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.formula_refs
    ADD CONSTRAINT formula_refs_owner_kind_owner_id_question_code_key UNIQUE (owner_kind, owner_id, question_code);


--
-- Name: formula_refs formula_refs_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.formula_refs
    ADD CONSTRAINT formula_refs_pkey PRIMARY KEY (id);


--
-- Name: id_map id_map_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.id_map
    ADD CONSTRAINT id_map_pkey PRIMARY KEY (import_source_id, entity, source_ref);


--
-- Name: import_sources import_sources_kind_source_ref_digest_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.import_sources
    ADD CONSTRAINT import_sources_kind_source_ref_digest_key UNIQUE (kind, source_ref, digest);


--
-- Name: import_sources import_sources_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.import_sources
    ADD CONSTRAINT import_sources_pkey PRIMARY KEY (id);


--
-- Name: media_assets media_assets_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.media_assets
    ADD CONSTRAINT media_assets_pkey PRIMARY KEY (id);


--
-- Name: media_assets media_assets_sha256_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.media_assets
    ADD CONSTRAINT media_assets_sha256_key UNIQUE (sha256);


--
-- Name: media_owner_kinds media_owner_kinds_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.media_owner_kinds
    ADD CONSTRAINT media_owner_kinds_pkey PRIMARY KEY (code);


--
-- Name: missing_policies missing_policies_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.missing_policies
    ADD CONSTRAINT missing_policies_pkey PRIMARY KEY (code);


--
-- Name: missing_policies missing_policies_ui_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.missing_policies
    ADD CONSTRAINT missing_policies_ui_code_key UNIQUE (ui_code);


--
-- Name: question_type_aliases question_type_aliases_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.question_type_aliases
    ADD CONSTRAINT question_type_aliases_pkey PRIMARY KEY (constructor_code);


--
-- Name: question_type_registry question_type_registry_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.question_type_registry
    ADD CONSTRAINT question_type_registry_pkey PRIMARY KEY (code);


--
-- Name: questions questions_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.questions
    ADD CONSTRAINT questions_pkey PRIMARY KEY (id);


--
-- Name: respondent_kinds respondent_kinds_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.respondent_kinds
    ADD CONSTRAINT respondent_kinds_pkey PRIMARY KEY (code);


--
-- Name: respondent_kinds respondent_kinds_ui_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.respondent_kinds
    ADD CONSTRAINT respondent_kinds_ui_code_key UNIQUE (ui_code);


--
-- Name: reverse_modes reverse_modes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.reverse_modes
    ADD CONSTRAINT reverse_modes_pkey PRIMARY KEY (code);


--
-- Name: rights_statuses rights_statuses_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.rights_statuses
    ADD CONSTRAINT rights_statuses_pkey PRIMARY KEY (code);


--
-- Name: rights_statuses rights_statuses_ui_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.rights_statuses
    ADD CONSTRAINT rights_statuses_ui_code_key UNIQUE (ui_code);


--
-- Name: schedule_modes schedule_modes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.schedule_modes
    ADD CONSTRAINT schedule_modes_pkey PRIMARY KEY (code);


--
-- Name: scoring_modes scoring_modes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.scoring_modes
    ADD CONSTRAINT scoring_modes_pkey PRIMARY KEY (code);


--
-- Name: survey_access_codes survey_access_codes_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_access_codes
    ADD CONSTRAINT survey_access_codes_code_key UNIQUE (code);


--
-- Name: survey_access_codes survey_access_codes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_access_codes
    ADD CONSTRAINT survey_access_codes_pkey PRIMARY KEY (id);


--
-- Name: survey_answer_option_selections survey_answer_option_selections_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_answer_option_selections
    ADD CONSTRAINT survey_answer_option_selections_pkey PRIMARY KEY (answer_id, option_id);


--
-- Name: survey_assignment_schedules survey_assignment_schedules_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignment_schedules
    ADD CONSTRAINT survey_assignment_schedules_pkey PRIMARY KEY (id);


--
-- Name: survey_assignments survey_assignments_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignments
    ADD CONSTRAINT survey_assignments_pkey PRIMARY KEY (id);


--
-- Name: survey_categories survey_categories_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_categories
    ADD CONSTRAINT survey_categories_pkey PRIMARY KEY (code);


--
-- Name: survey_flow_nodes survey_flow_nodes_id_template_version_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_flow_nodes
    ADD CONSTRAINT survey_flow_nodes_id_template_version_id_key UNIQUE (id, template_version_id);


--
-- Name: survey_flow_nodes survey_flow_nodes_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_flow_nodes
    ADD CONSTRAINT survey_flow_nodes_pkey PRIMARY KEY (id);


--
-- Name: survey_instance_questions survey_instance_questions_id_template_question_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_questions
    ADD CONSTRAINT survey_instance_questions_id_template_question_id_key UNIQUE (id, template_question_id);


--
-- Name: survey_instance_questions survey_instance_questions_instance_id_template_question_id__key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_questions
    ADD CONSTRAINT survey_instance_questions_instance_id_template_question_id__key UNIQUE (instance_id, template_question_id, occurrence_number);


--
-- Name: survey_instance_questions survey_instance_questions_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_questions
    ADD CONSTRAINT survey_instance_questions_pkey PRIMARY KEY (id);


--
-- Name: survey_instance_score_runs survey_instance_score_runs_id_scoring_profile_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_runs
    ADD CONSTRAINT survey_instance_score_runs_id_scoring_profile_id_key UNIQUE (id, scoring_profile_id);


--
-- Name: survey_instance_score_runs survey_instance_score_runs_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_runs
    ADD CONSTRAINT survey_instance_score_runs_pkey PRIMARY KEY (id);


--
-- Name: survey_instance_score_values survey_instance_score_values_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_values
    ADD CONSTRAINT survey_instance_score_values_pkey PRIMARY KEY (id);


--
-- Name: survey_instance_score_values survey_instance_score_values_score_run_id_score_scale_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_values
    ADD CONSTRAINT survey_instance_score_values_score_run_id_score_scale_id_key UNIQUE (score_run_id, score_scale_id);


--
-- Name: survey_instances survey_instances_id_template_version_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instances
    ADD CONSTRAINT survey_instances_id_template_version_id_key UNIQUE (id, template_version_id);


--
-- Name: survey_instances survey_instances_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instances
    ADD CONSTRAINT survey_instances_pkey PRIMARY KEY (id);


--
-- Name: survey_methodologies survey_methodologies_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_methodologies
    ADD CONSTRAINT survey_methodologies_code_key UNIQUE (code);


--
-- Name: survey_methodologies survey_methodologies_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_methodologies
    ADD CONSTRAINT survey_methodologies_pkey PRIMARY KEY (id);


--
-- Name: survey_methodology_versions survey_methodology_versions_id_methodology_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_methodology_versions
    ADD CONSTRAINT survey_methodology_versions_id_methodology_id_key UNIQUE (id, methodology_id);


--
-- Name: survey_methodology_versions survey_methodology_versions_methodology_id_version_label_la_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_methodology_versions
    ADD CONSTRAINT survey_methodology_versions_methodology_id_version_label_la_key UNIQUE (methodology_id, version_label, language_code);


--
-- Name: survey_methodology_versions survey_methodology_versions_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_methodology_versions
    ADD CONSTRAINT survey_methodology_versions_pkey PRIMARY KEY (id);


--
-- Name: survey_option_scores survey_option_scores_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_option_scores
    ADD CONSTRAINT survey_option_scores_pkey PRIMARY KEY (id);


--
-- Name: survey_option_scores survey_option_scores_score_scale_item_id_option_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_option_scores
    ADD CONSTRAINT survey_option_scores_score_scale_item_id_option_id_key UNIQUE (score_scale_item_id, option_id);


--
-- Name: survey_question_options survey_question_options_id_template_question_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_options
    ADD CONSTRAINT survey_question_options_id_template_question_id_key UNIQUE (id, template_question_id);


--
-- Name: survey_question_options survey_question_options_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_options
    ADD CONSTRAINT survey_question_options_pkey PRIMARY KEY (id);


--
-- Name: survey_question_options survey_question_options_template_question_id_option_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_options
    ADD CONSTRAINT survey_question_options_template_question_id_option_code_key UNIQUE (template_question_id, option_code);


--
-- Name: survey_question_options survey_question_options_template_question_id_order_number_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_options
    ADD CONSTRAINT survey_question_options_template_question_id_order_number_key UNIQUE (template_question_id, order_number);


--
-- Name: survey_question_scoring survey_question_scoring_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_scoring
    ADD CONSTRAINT survey_question_scoring_pkey PRIMARY KEY (id);


--
-- Name: survey_question_scoring survey_question_scoring_scoring_profile_id_template_questio_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_scoring
    ADD CONSTRAINT survey_question_scoring_scoring_profile_id_template_questio_key UNIQUE (scoring_profile_id, template_question_id);


--
-- Name: survey_schedule_times survey_schedule_times_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_schedule_times
    ADD CONSTRAINT survey_schedule_times_pkey PRIMARY KEY (id);


--
-- Name: survey_schedule_times survey_schedule_times_schedule_id_time_of_day_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_schedule_times
    ADD CONSTRAINT survey_schedule_times_schedule_id_time_of_day_key UNIQUE (schedule_id, time_of_day);


--
-- Name: survey_score_cutoffs survey_score_cutoffs_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_cutoffs
    ADD CONSTRAINT survey_score_cutoffs_pkey PRIMARY KEY (id);


--
-- Name: survey_score_cutoffs survey_score_cutoffs_score_scale_id_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_cutoffs
    ADD CONSTRAINT survey_score_cutoffs_score_scale_id_code_key UNIQUE (score_scale_id, code);


--
-- Name: survey_score_scale_items survey_score_scale_items_id_template_question_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scale_items
    ADD CONSTRAINT survey_score_scale_items_id_template_question_id_key UNIQUE (id, template_question_id);


--
-- Name: survey_score_scale_items survey_score_scale_items_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scale_items
    ADD CONSTRAINT survey_score_scale_items_pkey PRIMARY KEY (id);


--
-- Name: survey_score_scale_items survey_score_scale_items_score_scale_id_item_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scale_items
    ADD CONSTRAINT survey_score_scale_items_score_scale_id_item_code_key UNIQUE (score_scale_id, item_code);


--
-- Name: survey_score_scales survey_score_scales_id_scoring_profile_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scales
    ADD CONSTRAINT survey_score_scales_id_scoring_profile_id_key UNIQUE (id, scoring_profile_id);


--
-- Name: survey_score_scales survey_score_scales_id_scoring_profile_id_template_version__key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scales
    ADD CONSTRAINT survey_score_scales_id_scoring_profile_id_template_version__key UNIQUE (id, scoring_profile_id, template_version_id);


--
-- Name: survey_score_scales survey_score_scales_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scales
    ADD CONSTRAINT survey_score_scales_pkey PRIMARY KEY (id);


--
-- Name: survey_score_scales survey_score_scales_scoring_profile_id_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scales
    ADD CONSTRAINT survey_score_scales_scoring_profile_id_code_key UNIQUE (scoring_profile_id, code);


--
-- Name: survey_scoring_profiles survey_scoring_profiles_id_template_version_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_scoring_profiles
    ADD CONSTRAINT survey_scoring_profiles_id_template_version_id_key UNIQUE (id, template_version_id);


--
-- Name: survey_scoring_profiles survey_scoring_profiles_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_scoring_profiles
    ADD CONSTRAINT survey_scoring_profiles_pkey PRIMARY KEY (id);


--
-- Name: survey_scoring_profiles survey_scoring_profiles_template_version_id_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_scoring_profiles
    ADD CONSTRAINT survey_scoring_profiles_template_version_id_code_key UNIQUE (template_version_id, code);


--
-- Name: survey_sections survey_sections_flow_node_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_sections
    ADD CONSTRAINT survey_sections_flow_node_id_key UNIQUE (flow_node_id);


--
-- Name: survey_sections survey_sections_id_template_version_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_sections
    ADD CONSTRAINT survey_sections_id_template_version_id_key UNIQUE (id, template_version_id);


--
-- Name: survey_sections survey_sections_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_sections
    ADD CONSTRAINT survey_sections_pkey PRIMARY KEY (id);


--
-- Name: survey_sections survey_sections_template_version_id_order_number_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_sections
    ADD CONSTRAINT survey_sections_template_version_id_order_number_key UNIQUE (template_version_id, order_number);


--
-- Name: survey_template_questions survey_template_questions_flow_node_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_flow_node_id_key UNIQUE (flow_node_id);


--
-- Name: survey_template_questions survey_template_questions_id_template_version_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_id_template_version_id_key UNIQUE (id, template_version_id);


--
-- Name: survey_template_questions survey_template_questions_id_template_version_id_section_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_id_template_version_id_section_id_key UNIQUE (id, template_version_id, section_id);


--
-- Name: survey_template_questions survey_template_questions_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_pkey PRIMARY KEY (id);


--
-- Name: survey_template_questions survey_template_questions_template_version_id_question_code_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_template_version_id_question_code_key UNIQUE (template_version_id, question_code);


--
-- Name: survey_template_versions survey_template_versions_id_survey_template_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_id_survey_template_id_key UNIQUE (id, survey_template_id);


--
-- Name: survey_template_versions survey_template_versions_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_pkey PRIMARY KEY (id);


--
-- Name: survey_template_versions survey_template_versions_survey_template_id_version_number_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_survey_template_id_version_number_key UNIQUE (survey_template_id, version_number);


--
-- Name: patient_notifications patient_notifications_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.patient_notifications
    ADD CONSTRAINT patient_notifications_pkey PRIMARY KEY (id);


--
-- Name: survey_templates survey_templates_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_pkey PRIMARY KEY (id);


--
-- Name: survey_templates survey_templates_public_id_key; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_public_id_key UNIQUE (public_id);


--
-- Name: survey_transitions survey_transitions_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_transitions
    ADD CONSTRAINT survey_transitions_pkey PRIMARY KEY (id);


--
-- Name: survey_visibility_rules survey_visibility_rules_pkey; Type: CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_visibility_rules
    ADD CONSTRAINT survey_visibility_rules_pkey PRIMARY KEY (id);


--
-- Name: account_patient_links account_patient_links_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.account_patient_links
    ADD CONSTRAINT account_patient_links_pkey PRIMARY KEY (account_id, patient_id, relationship_code);


--
-- Name: account_roles account_roles_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.account_roles
    ADD CONSTRAINT account_roles_pkey PRIMARY KEY (account_id, role_code);


--
-- Name: accounts accounts_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.accounts
    ADD CONSTRAINT accounts_pkey PRIMARY KEY (id);


--
-- Name: admin_audit_log admin_audit_log_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.admin_audit_log
    ADD CONSTRAINT admin_audit_log_pkey PRIMARY KEY (id);


--
-- Name: clinician_hidden_patients clinician_hidden_patients_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_hidden_patients
    ADD CONSTRAINT clinician_hidden_patients_pkey PRIMARY KEY (clinician_account_id, patient_id);


--
-- Name: clinician_history clinician_history_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_history
    ADD CONSTRAINT clinician_history_pkey PRIMARY KEY (id);


--
-- Name: clinician_patients clinician_patients_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_patients
    ADD CONSTRAINT clinician_patients_pkey PRIMARY KEY (clinician_account_id, patient_id);


--
-- Name: credentials credentials_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.credentials
    ADD CONSTRAINT credentials_pkey PRIMARY KEY (account_id);


--
-- Name: doctor_profiles doctor_profiles_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.doctor_profiles
    ADD CONSTRAINT doctor_profiles_pkey PRIMARY KEY (account_id);


--
-- Name: patient_diseases patient_diseases_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.patient_diseases
    ADD CONSTRAINT patient_diseases_pkey PRIMARY KEY (id);


--
-- Name: patient_medications patient_medications_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.patient_medications
    ADD CONSTRAINT patient_medications_pkey PRIMARY KEY (id);


--
-- Name: patient_profiles patient_profiles_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.patient_profiles
    ADD CONSTRAINT patient_profiles_pkey PRIMARY KEY (patient_id);


--
-- Name: sessions sessions_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.sessions
    ADD CONSTRAINT sessions_pkey PRIMARY KEY (token_hash);


--
-- Name: accounts uq_accounts_provider_subject; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.accounts
    ADD CONSTRAINT uq_accounts_provider_subject UNIQUE (identity_provider, external_subject);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);


--
-- Name: idx_helper_messages_conversation_time; Type: INDEX; Schema: helper; Owner: -
--

CREATE INDEX idx_helper_messages_conversation_time ON helper.messages USING btree (conversation_id, time_creation);


--
-- Name: idx_helper_messages_user_time; Type: INDEX; Schema: helper; Owner: -
--

CREATE INDEX idx_helper_messages_user_time ON helper.messages USING btree (user_id, time_creation DESC);


--
-- Name: idx_kb_chunks_doc; Type: INDEX; Schema: helper; Owner: -
--

CREATE INDEX idx_kb_chunks_doc ON helper.kb_chunks USING btree (doc_id, ordinal);


--
-- Name: idx_kb_chunks_tsv; Type: INDEX; Schema: helper; Owner: -
--

CREATE INDEX idx_kb_chunks_tsv ON helper.kb_chunks USING gin (tsv);


--
-- Name: idx_kb_documents_methodology; Type: INDEX; Schema: helper; Owner: -
--

CREATE INDEX idx_kb_documents_methodology ON helper.kb_documents USING btree (methodology_version_id);


--
-- Name: idx_kb_documents_sha; Type: INDEX; Schema: helper; Owner: -
--

CREATE INDEX idx_kb_documents_sha ON helper.kb_documents USING btree (sha256);


--
-- Name: idx_kb_documents_survey; Type: INDEX; Schema: helper; Owner: -
--

CREATE INDEX idx_kb_documents_survey ON helper.kb_documents USING btree (survey_template_id, uploaded_at DESC);


--
-- Name: idx_access_codes_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_access_codes_template ON surveys.survey_access_codes USING btree (survey_template_id);


--
-- Name: idx_telemetry_errors_client_received_at; Type: INDEX; Schema: ops; Owner: -
--

CREATE INDEX idx_telemetry_errors_client_received_at ON ops.telemetry_errors USING btree (client_hash, received_at DESC);


--
-- Name: INDEX idx_telemetry_errors_client_received_at; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON INDEX ops.idx_telemetry_errors_client_received_at IS 'Разбор «что происходит у одной установки»: последние отчёты одного client_hash.';


--
-- Name: idx_telemetry_errors_kind_received_at; Type: INDEX; Schema: ops; Owner: -
--

CREATE INDEX idx_telemetry_errors_kind_received_at ON ops.telemetry_errors USING btree (kind, received_at DESC);


--
-- Name: INDEX idx_telemetry_errors_kind_received_at; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON INDEX ops.idx_telemetry_errors_kind_received_at IS 'Лента панели с фильтром по виду записи (kind): падения отдельно от ANR и логов.';


--
-- Name: idx_telemetry_errors_received_at; Type: INDEX; Schema: ops; Owner: -
--

CREATE INDEX idx_telemetry_errors_received_at ON ops.telemetry_errors USING btree (received_at DESC);


--
-- Name: INDEX idx_telemetry_errors_received_at; Type: COMMENT; Schema: ops; Owner: -
--

COMMENT ON INDEX ops.idx_telemetry_errors_received_at IS 'Лента панели «последние отчёты сверху» (GET /api/telemetry/errors) без сортировки всей таблицы.';


--
-- Name: idx_answers_client_id; Type: INDEX; Schema: surveys; Owner: -
--

CREATE UNIQUE INDEX idx_answers_client_id ON surveys.answers USING btree (client_id) WHERE (client_id IS NOT NULL);


--
-- Name: idx_answers_instance_question_time; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_answers_instance_question_time ON surveys.answers USING btree (instance_question_id, answered_at DESC);


--
-- Name: idx_answers_template_question; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_answers_template_question ON surveys.answers USING btree (template_question_id);


--
-- Name: idx_assignments_patient_active; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_assignments_patient_active ON surveys.survey_assignments USING btree (patient_id, is_active);


--
-- Name: idx_assignments_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_assignments_template ON surveys.survey_assignments USING btree (survey_template_id);


--
-- Name: idx_clinician_favorites_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_clinician_favorites_template ON surveys.clinician_favorites USING btree (template_id);


--
-- Name: idx_clinician_grants_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_clinician_grants_template ON surveys.clinician_survey_grants USING btree (template_id);


--
-- Name: idx_clinician_notes_patient_time; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_clinician_notes_patient_time ON surveys.clinician_patient_notes USING btree (clinician_account_id, patient_id, created_at DESC);


--
-- Name: idx_definition_changes_entity; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_definition_changes_entity ON surveys.definition_changes USING btree (entity_kind, entity_id, changed_at DESC);


--
-- Name: idx_definition_changes_version; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_definition_changes_version ON surveys.definition_changes USING btree (survey_template_version_id, changed_at DESC);


--
-- Name: idx_flow_nodes_version; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_flow_nodes_version ON surveys.survey_flow_nodes USING btree (template_version_id, node_type);


--
-- Name: idx_formula_refs_owner; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_formula_refs_owner ON surveys.formula_refs USING btree (owner_kind, owner_id);


--
-- Name: idx_formula_refs_question; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_formula_refs_question ON surveys.formula_refs USING btree (template_question_id);


--
-- Name: idx_id_map_source_ref; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_id_map_source_ref ON surveys.id_map USING btree (source_ref);


--
-- Name: idx_id_map_target; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_id_map_target ON surveys.id_map USING btree (entity, target_id);


--
-- Name: idx_import_sources_ref; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_import_sources_ref ON surveys.import_sources USING btree (kind, source_ref, imported_at DESC);


--
-- Name: idx_instance_questions_instance_order; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_instance_questions_instance_order ON surveys.survey_instance_questions USING btree (instance_id, order_number);


--
-- Name: idx_instances_assignment; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_instances_assignment ON surveys.survey_instances USING btree (assignment_id) WHERE (assignment_id IS NOT NULL);


--
-- Name: idx_instances_plan_block; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_instances_plan_block ON surveys.survey_instances USING btree (user_id, template_id, plan_block_id) WHERE (plan_block_id IS NOT NULL);


--
-- Name: INDEX idx_instances_plan_block; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON INDEX surveys.idx_instances_plan_block IS 'Последнее завершённое прохождение по блоку плана таймлайна: ответы тест-блока — источник набора вопросов для блока периода с sourceTestId (SurveyRepeatSelector). Частичный — только строки с plan_block_id.';


--
-- Name: idx_instances_repeat_completed; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_instances_repeat_completed ON surveys.survey_instances USING btree (user_id, template_id, completed_at DESC) WHERE ((repeat_type = 'full'::text) AND (status = 'completed'::text));


--
-- Name: INDEX idx_instances_repeat_completed; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON INDEX surveys.idx_instances_repeat_completed IS 'Последнее завершённое полное прохождение пациента по шаблону: выбор адаптивного режима при создании прохождения (SurveyRepeatSelector). Частичный — только full/completed; упорядочен по completed_at DESC.';


--
-- Name: idx_instances_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_instances_template ON surveys.survey_instances USING btree (template_id);


--
-- Name: idx_instances_user_date; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_instances_user_date ON surveys.survey_instances USING btree (user_id, started_at DESC);


--
-- Name: idx_instances_version; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_instances_version ON surveys.survey_instances USING btree (template_version_id, status);


--
-- Name: idx_media_created; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_media_created ON surveys.media_assets USING btree (created_at DESC);


--
-- Name: idx_media_owner; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_media_owner ON surveys.media_assets USING btree (owner_kind, owner_id);


--
-- Name: idx_options_question_order; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_options_question_order ON surveys.survey_question_options USING btree (template_question_id, order_number);


--
-- Name: idx_options_with_visibility; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_options_with_visibility ON surveys.survey_question_options USING btree (template_question_id) WHERE (visibility_rule IS NOT NULL);


--
-- Name: idx_patient_notifications_patient_created; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_patient_notifications_patient_created ON surveys.patient_notifications USING btree (patient_id, created_at DESC);


--
-- Name: INDEX idx_patient_notifications_patient_created; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON INDEX surveys.idx_patient_notifications_patient_created IS 'Лента пациента GET /api/notifications: выборка «мои уведомления, новые сверху» без скана и сортировки всех уведомлений.';


--
-- Name: idx_patient_notifications_patient_unread; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_patient_notifications_patient_unread ON surveys.patient_notifications USING btree (patient_id) WHERE (read_at IS NULL);


--
-- Name: INDEX idx_patient_notifications_patient_unread; Type: COMMENT; Schema: surveys; Owner: -
--

COMMENT ON INDEX surveys.idx_patient_notifications_patient_unread IS 'Счётчик непрочитанных (unread в GET /api/notifications) и «отметить всё прочитанным»: частичный — только непрочитанные строки.';


--
-- Name: idx_question_scoring_profile; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_question_scoring_profile ON surveys.survey_question_scoring USING btree (scoring_profile_id);


--
-- Name: idx_question_scoring_question; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_question_scoring_question ON surveys.survey_question_scoring USING btree (template_question_id);


--
-- Name: idx_schedule_times_schedule; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_schedule_times_schedule ON surveys.survey_schedule_times USING btree (schedule_id, order_number);


--
-- Name: idx_score_runs_instance_time; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_score_runs_instance_time ON surveys.survey_instance_score_runs USING btree (instance_id, started_at DESC);


--
-- Name: idx_score_values_run; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_score_values_run ON surveys.survey_instance_score_values USING btree (score_run_id);


--
-- Name: idx_sections_version_order; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_sections_version_order ON surveys.survey_sections USING btree (template_version_id, order_number);


--
-- Name: idx_survey_templates_access_active; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_survey_templates_access_active ON surveys.survey_templates USING btree (access_level, is_archived);


--
-- Name: idx_survey_templates_creator; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_survey_templates_creator ON surveys.survey_templates USING btree (created_by_account_id);


--
-- Name: idx_survey_templates_respondent; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_survey_templates_respondent ON surveys.survey_templates USING btree (respondent_code);


--
-- Name: idx_survey_templates_title_lower; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_survey_templates_title_lower ON surveys.survey_templates USING btree (lower(title));


--
-- Name: idx_template_questions_source; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_template_questions_source ON surveys.survey_template_questions USING btree (source_question_id) WHERE (source_question_id IS NOT NULL);


--
-- Name: idx_template_questions_version_order; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_template_questions_version_order ON surveys.survey_template_questions USING btree (template_version_id, section_id, order_number);


--
-- Name: idx_template_versions_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_template_versions_template ON surveys.survey_template_versions USING btree (survey_template_id, version_number DESC);


--
-- Name: idx_transitions_from_node; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_transitions_from_node ON surveys.survey_transitions USING btree (template_version_id, from_node_id, priority);


--
-- Name: idx_transitions_group; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_transitions_group ON surveys.survey_transitions USING btree (template_version_id, group_ref) WHERE (group_ref IS NOT NULL);


--
-- Name: idx_transitions_origin; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_transitions_origin ON surveys.survey_transitions USING btree (template_version_id, origin);


--
-- Name: idx_versions_definition_gin; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_versions_definition_gin ON surveys.survey_template_versions USING gin (definition jsonb_path_ops);


--
-- Name: idx_versions_digest; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_versions_digest ON surveys.survey_template_versions USING btree (definition_digest);


--
-- Name: idx_versions_template_status; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_versions_template_status ON surveys.survey_template_versions USING btree (survey_template_id, status);


--
-- Name: idx_visibility_target; Type: INDEX; Schema: surveys; Owner: -
--

CREATE INDEX idx_visibility_target ON surveys.survey_visibility_rules USING btree (template_version_id, target_node_id, priority);


--
-- Name: one_active_assignment_per_patient_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE UNIQUE INDEX one_active_assignment_per_patient_template ON surveys.survey_assignments USING btree (patient_id, survey_template_id) WHERE is_active;


--
-- Name: one_instance_per_patient_template_start; Type: INDEX; Schema: surveys; Owner: -
--

CREATE UNIQUE INDEX one_instance_per_patient_template_start ON surveys.survey_instances USING btree (user_id, template_id, started_at);


--
-- Name: one_open_draft_per_template; Type: INDEX; Schema: surveys; Owner: -
--

CREATE UNIQUE INDEX one_open_draft_per_template ON surveys.survey_template_versions USING btree (survey_template_id) WHERE (status = 'draft'::text);


--
-- Name: idx_accounts_email_hash; Type: INDEX; Schema: users; Owner: -
--

CREATE UNIQUE INDEX idx_accounts_email_hash ON users.accounts USING btree (email_hash) WHERE (email_hash IS NOT NULL);


--
-- Name: idx_admin_audit_actor; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_admin_audit_actor ON users.admin_audit_log USING btree (actor_account_id);


--
-- Name: INDEX idx_admin_audit_actor; Type: COMMENT; Schema: users; Owner: -
--

COMMENT ON INDEX users.idx_admin_audit_actor IS 'Поиск строк журнала по actor_account_id: ON DELETE SET NULL при удалении аккаунта и фильтр «кто выполнял действия» без скана всего журнала.';


--
-- Name: idx_admin_audit_created_at; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_admin_audit_created_at ON users.admin_audit_log USING btree (created_at DESC, id DESC);


--
-- Name: idx_clinician_history_clinician_time; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_clinician_history_clinician_time ON users.clinician_history USING btree (clinician_account_id, created_at DESC);


--
-- Name: idx_clinician_patients_clinician; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_clinician_patients_clinician ON users.clinician_patients USING btree (clinician_account_id);


--
-- Name: idx_clinician_patients_patient_status; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_clinician_patients_patient_status ON users.clinician_patients USING btree (patient_id, status);


--
-- Name: idx_clinician_patients_request_id; Type: INDEX; Schema: users; Owner: -
--

CREATE UNIQUE INDEX idx_clinician_patients_request_id ON users.clinician_patients USING btree (id);


--
-- Name: idx_hidden_patients_clinician; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_hidden_patients_clinician ON users.clinician_hidden_patients USING btree (clinician_account_id);


--
-- Name: idx_patient_diseases_patient; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_patient_diseases_patient ON users.patient_diseases USING btree (patient_id);


--
-- Name: idx_patient_medications_patient; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_patient_medications_patient ON users.patient_medications USING btree (patient_id);


--
-- Name: idx_sessions_account; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_sessions_account ON users.sessions USING btree (account_id);


--
-- Name: idx_users_name_hash; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_users_name_hash ON users.users USING btree (name_hash) WHERE (name_hash IS NOT NULL);


--
-- Name: idx_users_surname_hash; Type: INDEX; Schema: users; Owner: -
--

CREATE INDEX idx_users_surname_hash ON users.users USING btree (surname_hash) WHERE (surname_hash IS NOT NULL);


--
-- Name: survey_score_cutoffs trg_audit_cutoffs; Type: TRIGGER; Schema: surveys; Owner: -
--

CREATE TRIGGER trg_audit_cutoffs AFTER INSERT OR DELETE OR UPDATE ON surveys.survey_score_cutoffs FOR EACH ROW EXECUTE FUNCTION surveys.fn_log_definition_change();


--
-- Name: survey_scoring_profiles trg_audit_scoring_profiles; Type: TRIGGER; Schema: surveys; Owner: -
--

CREATE TRIGGER trg_audit_scoring_profiles AFTER INSERT OR DELETE OR UPDATE ON surveys.survey_scoring_profiles FOR EACH ROW EXECUTE FUNCTION surveys.fn_log_definition_change();


--
-- Name: survey_template_versions trg_audit_versions; Type: TRIGGER; Schema: surveys; Owner: -
--

CREATE TRIGGER trg_audit_versions AFTER INSERT OR DELETE OR UPDATE ON surveys.survey_template_versions FOR EACH ROW EXECUTE FUNCTION surveys.fn_log_definition_change();


--
-- Name: survey_schedule_times trg_schedule_times_sync; Type: TRIGGER; Schema: surveys; Owner: -
--

CREATE TRIGGER trg_schedule_times_sync AFTER INSERT OR DELETE OR UPDATE ON surveys.survey_schedule_times FOR EACH ROW EXECUTE FUNCTION surveys.sync_schedule_first_time();


--
-- Name: survey_template_versions trg_version_immutable; Type: TRIGGER; Schema: surveys; Owner: -
--

CREATE TRIGGER trg_version_immutable BEFORE UPDATE ON surveys.survey_template_versions FOR EACH ROW EXECUTE FUNCTION surveys.fn_forbid_published_change();


--
-- Name: conversations conversations_patient_id_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.conversations
    ADD CONSTRAINT conversations_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE RESTRICT;


--
-- Name: kb_chunks kb_chunks_doc_id_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_chunks
    ADD CONSTRAINT kb_chunks_doc_id_fkey FOREIGN KEY (doc_id) REFERENCES helper.kb_documents(id) ON DELETE CASCADE;


--
-- Name: kb_documents kb_documents_extension_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_extension_fkey FOREIGN KEY (extension) REFERENCES helper.kb_file_formats(extension);


--
-- Name: kb_documents kb_documents_methodology_version_id_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_methodology_version_id_fkey FOREIGN KEY (methodology_version_id) REFERENCES surveys.survey_methodology_versions(id) ON DELETE SET NULL;


--
-- Name: kb_documents kb_documents_rights_status_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_rights_status_fkey FOREIGN KEY (rights_status) REFERENCES surveys.rights_statuses(code);


--
-- Name: kb_documents kb_documents_survey_template_id_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_survey_template_id_fkey FOREIGN KEY (survey_template_id) REFERENCES surveys.survey_templates(id) ON DELETE CASCADE;


--
-- Name: kb_documents kb_documents_survey_version_id_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_survey_version_id_fkey FOREIGN KEY (survey_version_id) REFERENCES surveys.survey_template_versions(id) ON DELETE SET NULL;


--
-- Name: kb_documents kb_documents_uploaded_by_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.kb_documents
    ADD CONSTRAINT kb_documents_uploaded_by_fkey FOREIGN KEY (uploaded_by) REFERENCES users.accounts(id) ON DELETE RESTRICT;


--
-- Name: messages messages_conversation_id_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.messages
    ADD CONSTRAINT messages_conversation_id_fkey FOREIGN KEY (conversation_id) REFERENCES helper.conversations(id) ON DELETE RESTRICT;


--
-- Name: messages messages_user_id_fkey; Type: FK CONSTRAINT; Schema: helper; Owner: -
--

ALTER TABLE ONLY helper.messages
    ADD CONSTRAINT messages_user_id_fkey FOREIGN KEY (user_id) REFERENCES users.users(id) ON DELETE RESTRICT;


--
-- Name: answers answers_instance_question_id_template_question_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.answers
    ADD CONSTRAINT answers_instance_question_id_template_question_id_fkey FOREIGN KEY (instance_question_id, template_question_id) REFERENCES surveys.survey_instance_questions(id, template_question_id) ON DELETE RESTRICT;


--
-- Name: category_labels category_labels_category_code_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.category_labels
    ADD CONSTRAINT category_labels_category_code_fkey FOREIGN KEY (category_code) REFERENCES surveys.survey_categories(code) ON UPDATE CASCADE;


--
-- Name: clinician_favorites clinician_favorites_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_favorites
    ADD CONSTRAINT clinician_favorites_account_id_fkey FOREIGN KEY (account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: clinician_favorites clinician_favorites_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_favorites
    ADD CONSTRAINT clinician_favorites_template_id_fkey FOREIGN KEY (template_id) REFERENCES surveys.survey_templates(id) ON DELETE CASCADE;


--
-- Name: clinician_patient_notes clinician_patient_notes_clinician_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_patient_notes
    ADD CONSTRAINT clinician_patient_notes_clinician_account_id_fkey FOREIGN KEY (clinician_account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: clinician_patient_notes clinician_patient_notes_patient_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_patient_notes
    ADD CONSTRAINT clinician_patient_notes_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: clinician_patient_visits clinician_patient_visits_clinician_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_patient_visits
    ADD CONSTRAINT clinician_patient_visits_clinician_account_id_fkey FOREIGN KEY (clinician_account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: clinician_patient_visits clinician_patient_visits_patient_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_patient_visits
    ADD CONSTRAINT clinician_patient_visits_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: clinician_survey_grants clinician_survey_grants_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_survey_grants
    ADD CONSTRAINT clinician_survey_grants_account_id_fkey FOREIGN KEY (account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: clinician_survey_grants clinician_survey_grants_source_code_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_survey_grants
    ADD CONSTRAINT clinician_survey_grants_source_code_id_fkey FOREIGN KEY (source_code_id) REFERENCES surveys.survey_access_codes(id) ON DELETE SET NULL;


--
-- Name: clinician_survey_grants clinician_survey_grants_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.clinician_survey_grants
    ADD CONSTRAINT clinician_survey_grants_template_id_fkey FOREIGN KEY (template_id) REFERENCES surveys.survey_templates(id) ON DELETE CASCADE;


--
-- Name: definition_changes definition_changes_changed_by_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.definition_changes
    ADD CONSTRAINT definition_changes_changed_by_fkey FOREIGN KEY (changed_by) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: survey_sections fk_survey_sections_flow_node_version; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_sections
    ADD CONSTRAINT fk_survey_sections_flow_node_version FOREIGN KEY (flow_node_id, template_version_id) REFERENCES surveys.survey_flow_nodes(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_template_questions fk_template_questions_flow_node_version; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT fk_template_questions_flow_node_version FOREIGN KEY (flow_node_id, template_version_id) REFERENCES surveys.survey_flow_nodes(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: formula_refs formula_refs_template_question_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.formula_refs
    ADD CONSTRAINT formula_refs_template_question_id_template_version_id_fkey FOREIGN KEY (template_question_id, template_version_id) REFERENCES surveys.survey_template_questions(id, template_version_id) ON DELETE CASCADE;


--
-- Name: id_map id_map_import_source_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.id_map
    ADD CONSTRAINT id_map_import_source_id_fkey FOREIGN KEY (import_source_id) REFERENCES surveys.import_sources(id) ON DELETE CASCADE;


--
-- Name: import_sources import_sources_imported_by_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.import_sources
    ADD CONSTRAINT import_sources_imported_by_fkey FOREIGN KEY (imported_by) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: import_sources import_sources_survey_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.import_sources
    ADD CONSTRAINT import_sources_survey_template_id_fkey FOREIGN KEY (survey_template_id) REFERENCES surveys.survey_templates(id) ON DELETE SET NULL;


--
-- Name: media_assets media_assets_owner_kind_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.media_assets
    ADD CONSTRAINT media_assets_owner_kind_fkey FOREIGN KEY (owner_kind) REFERENCES surveys.media_owner_kinds(code) ON UPDATE CASCADE;


--
-- Name: media_assets media_assets_uploaded_by_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.media_assets
    ADD CONSTRAINT media_assets_uploaded_by_fkey FOREIGN KEY (uploaded_by) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: survey_methodology_versions methodology_versions_rights_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_methodology_versions
    ADD CONSTRAINT methodology_versions_rights_fk FOREIGN KEY (rights_status) REFERENCES surveys.rights_statuses(code) ON UPDATE CASCADE;


--
-- Name: question_type_aliases question_type_aliases_registry_code_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.question_type_aliases
    ADD CONSTRAINT question_type_aliases_registry_code_fkey FOREIGN KEY (registry_code) REFERENCES surveys.question_type_registry(code) ON UPDATE CASCADE;


--
-- Name: questions questions_default_type_code_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.questions
    ADD CONSTRAINT questions_default_type_code_fkey FOREIGN KEY (default_type_code) REFERENCES surveys.question_type_registry(code) ON DELETE RESTRICT;


--
-- Name: survey_score_scale_items scale_items_reverse_mode_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scale_items
    ADD CONSTRAINT scale_items_reverse_mode_fk FOREIGN KEY (reverse_method) REFERENCES surveys.reverse_modes(code) ON UPDATE CASCADE;


--
-- Name: survey_score_scale_items scale_items_scoring_mode_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scale_items
    ADD CONSTRAINT scale_items_scoring_mode_fk FOREIGN KEY (scoring_mode) REFERENCES surveys.scoring_modes(code) ON UPDATE CASCADE;


--
-- Name: survey_assignment_schedules schedules_frequency_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignment_schedules
    ADD CONSTRAINT schedules_frequency_fk FOREIGN KEY (frequency_type) REFERENCES surveys.schedule_modes(code) ON UPDATE CASCADE;


--
-- Name: survey_score_scales score_scales_aggregation_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scales
    ADD CONSTRAINT score_scales_aggregation_fk FOREIGN KEY (aggregation_method) REFERENCES surveys.formula_modes(code) ON UPDATE CASCADE;


--
-- Name: survey_scoring_profiles scoring_profiles_formula_mode_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_scoring_profiles
    ADD CONSTRAINT scoring_profiles_formula_mode_fk FOREIGN KEY (formula_mode) REFERENCES surveys.formula_modes(code) ON UPDATE CASCADE;


--
-- Name: survey_scoring_profiles scoring_profiles_missing_policy_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_scoring_profiles
    ADD CONSTRAINT scoring_profiles_missing_policy_fk FOREIGN KEY (missing_policy) REFERENCES surveys.missing_policies(code) ON UPDATE CASCADE;


--
-- Name: survey_access_codes survey_access_codes_created_by_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_access_codes
    ADD CONSTRAINT survey_access_codes_created_by_account_id_fkey FOREIGN KEY (created_by_account_id) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: survey_access_codes survey_access_codes_survey_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_access_codes
    ADD CONSTRAINT survey_access_codes_survey_template_id_fkey FOREIGN KEY (survey_template_id) REFERENCES surveys.survey_templates(id) ON DELETE CASCADE;


--
-- Name: survey_answer_option_selections survey_answer_option_selectio_answer_id_template_question__fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_answer_option_selections
    ADD CONSTRAINT survey_answer_option_selectio_answer_id_template_question__fkey FOREIGN KEY (answer_id, template_question_id) REFERENCES surveys.answers(id, template_question_id) ON DELETE CASCADE;


--
-- Name: survey_answer_option_selections survey_answer_option_selectio_option_id_template_question__fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_answer_option_selections
    ADD CONSTRAINT survey_answer_option_selectio_option_id_template_question__fkey FOREIGN KEY (option_id, template_question_id) REFERENCES surveys.survey_question_options(id, template_question_id) ON DELETE RESTRICT;


--
-- Name: survey_assignment_schedules survey_assignment_schedules_assignment_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignment_schedules
    ADD CONSTRAINT survey_assignment_schedules_assignment_id_fkey FOREIGN KEY (assignment_id) REFERENCES surveys.survey_assignments(id) ON DELETE RESTRICT;


--
-- Name: survey_assignments survey_assignments_assigned_by_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignments
    ADD CONSTRAINT survey_assignments_assigned_by_account_id_fkey FOREIGN KEY (assigned_by_account_id) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: survey_assignments survey_assignments_patient_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignments
    ADD CONSTRAINT survey_assignments_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE RESTRICT;


--
-- Name: survey_assignments survey_assignments_pinned_version_id_survey_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignments
    ADD CONSTRAINT survey_assignments_pinned_version_id_survey_template_id_fkey FOREIGN KEY (pinned_version_id, survey_template_id) REFERENCES surveys.survey_template_versions(id, survey_template_id) ON DELETE RESTRICT;


--
-- Name: survey_assignments survey_assignments_survey_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_assignments
    ADD CONSTRAINT survey_assignments_survey_template_id_fkey FOREIGN KEY (survey_template_id) REFERENCES surveys.survey_templates(id) ON DELETE RESTRICT;


--
-- Name: survey_flow_nodes survey_flow_nodes_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_flow_nodes
    ADD CONSTRAINT survey_flow_nodes_template_version_id_fkey FOREIGN KEY (template_version_id) REFERENCES surveys.survey_template_versions(id) ON DELETE RESTRICT;


--
-- Name: survey_instance_questions survey_instance_questions_instance_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_questions
    ADD CONSTRAINT survey_instance_questions_instance_id_template_version_id_fkey FOREIGN KEY (instance_id, template_version_id) REFERENCES surveys.survey_instances(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_instance_questions survey_instance_questions_template_question_id_template_ve_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_questions
    ADD CONSTRAINT survey_instance_questions_template_question_id_template_ve_fkey FOREIGN KEY (template_question_id, template_version_id) REFERENCES surveys.survey_template_questions(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_instance_score_runs survey_instance_score_runs_instance_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_runs
    ADD CONSTRAINT survey_instance_score_runs_instance_id_template_version_id_fkey FOREIGN KEY (instance_id, template_version_id) REFERENCES surveys.survey_instances(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_instance_score_runs survey_instance_score_runs_scoring_profile_id_template_ver_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_runs
    ADD CONSTRAINT survey_instance_score_runs_scoring_profile_id_template_ver_fkey FOREIGN KEY (scoring_profile_id, template_version_id) REFERENCES surveys.survey_scoring_profiles(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_instance_score_values survey_instance_score_values_score_run_id_scoring_profile__fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_values
    ADD CONSTRAINT survey_instance_score_values_score_run_id_scoring_profile__fkey FOREIGN KEY (score_run_id, scoring_profile_id) REFERENCES surveys.survey_instance_score_runs(id, scoring_profile_id) ON DELETE RESTRICT;


--
-- Name: survey_instance_score_values survey_instance_score_values_score_scale_id_scoring_profil_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instance_score_values
    ADD CONSTRAINT survey_instance_score_values_score_scale_id_scoring_profil_fkey FOREIGN KEY (score_scale_id, scoring_profile_id) REFERENCES surveys.survey_score_scales(id, scoring_profile_id) ON DELETE RESTRICT;


--
-- Name: survey_instances survey_instances_assignment_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instances
    ADD CONSTRAINT survey_instances_assignment_id_fkey FOREIGN KEY (assignment_id) REFERENCES surveys.survey_assignments(id) ON DELETE RESTRICT;


--
-- Name: survey_instances survey_instances_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instances
    ADD CONSTRAINT survey_instances_template_id_fkey FOREIGN KEY (template_id) REFERENCES surveys.survey_templates(id) ON DELETE RESTRICT;


--
-- Name: survey_instances survey_instances_template_version_id_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instances
    ADD CONSTRAINT survey_instances_template_version_id_template_id_fkey FOREIGN KEY (template_version_id, template_id) REFERENCES surveys.survey_template_versions(id, survey_template_id) ON DELETE RESTRICT;


--
-- Name: survey_instances survey_instances_user_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_instances
    ADD CONSTRAINT survey_instances_user_id_fkey FOREIGN KEY (user_id) REFERENCES users.users(id) ON DELETE RESTRICT;


--
-- Name: survey_methodology_versions survey_methodology_versions_methodology_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_methodology_versions
    ADD CONSTRAINT survey_methodology_versions_methodology_id_fkey FOREIGN KEY (methodology_id) REFERENCES surveys.survey_methodologies(id) ON DELETE RESTRICT;


--
-- Name: survey_option_scores survey_option_scores_option_id_template_question_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_option_scores
    ADD CONSTRAINT survey_option_scores_option_id_template_question_id_fkey FOREIGN KEY (option_id, template_question_id) REFERENCES surveys.survey_question_options(id, template_question_id) ON DELETE RESTRICT;


--
-- Name: survey_option_scores survey_option_scores_score_scale_item_id_template_question_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_option_scores
    ADD CONSTRAINT survey_option_scores_score_scale_item_id_template_question_fkey FOREIGN KEY (score_scale_item_id, template_question_id) REFERENCES surveys.survey_score_scale_items(id, template_question_id) ON DELETE RESTRICT;


--
-- Name: survey_question_options survey_question_options_template_question_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_options
    ADD CONSTRAINT survey_question_options_template_question_id_fkey FOREIGN KEY (template_question_id) REFERENCES surveys.survey_template_questions(id) ON DELETE RESTRICT;


--
-- Name: survey_question_scoring survey_question_scoring_reverse_mode_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_scoring
    ADD CONSTRAINT survey_question_scoring_reverse_mode_fkey FOREIGN KEY (reverse_mode) REFERENCES surveys.reverse_modes(code) ON UPDATE CASCADE;


--
-- Name: survey_question_scoring survey_question_scoring_scoring_mode_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_scoring
    ADD CONSTRAINT survey_question_scoring_scoring_mode_fkey FOREIGN KEY (scoring_mode) REFERENCES surveys.scoring_modes(code) ON UPDATE CASCADE;


--
-- Name: survey_question_scoring survey_question_scoring_scoring_profile_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_scoring
    ADD CONSTRAINT survey_question_scoring_scoring_profile_id_fkey FOREIGN KEY (scoring_profile_id) REFERENCES surveys.survey_scoring_profiles(id) ON DELETE CASCADE;


--
-- Name: survey_question_scoring survey_question_scoring_template_question_id_template_vers_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_question_scoring
    ADD CONSTRAINT survey_question_scoring_template_question_id_template_vers_fkey FOREIGN KEY (template_question_id, template_version_id) REFERENCES surveys.survey_template_questions(id, template_version_id) ON DELETE CASCADE;


--
-- Name: survey_schedule_times survey_schedule_times_schedule_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_schedule_times
    ADD CONSTRAINT survey_schedule_times_schedule_id_fkey FOREIGN KEY (schedule_id) REFERENCES surveys.survey_assignment_schedules(id) ON DELETE CASCADE;


--
-- Name: survey_score_cutoffs survey_score_cutoffs_score_scale_id_scoring_profile_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_cutoffs
    ADD CONSTRAINT survey_score_cutoffs_score_scale_id_scoring_profile_id_fkey FOREIGN KEY (score_scale_id, scoring_profile_id) REFERENCES surveys.survey_score_scales(id, scoring_profile_id) ON DELETE RESTRICT;


--
-- Name: survey_score_scale_items survey_score_scale_items_score_scale_id_scoring_profile_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scale_items
    ADD CONSTRAINT survey_score_scale_items_score_scale_id_scoring_profile_id_fkey FOREIGN KEY (score_scale_id, scoring_profile_id, template_version_id) REFERENCES surveys.survey_score_scales(id, scoring_profile_id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_score_scale_items survey_score_scale_items_template_question_id_template_ver_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scale_items
    ADD CONSTRAINT survey_score_scale_items_template_question_id_template_ver_fkey FOREIGN KEY (template_question_id, template_version_id) REFERENCES surveys.survey_template_questions(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_score_scales survey_score_scales_parent_scale_id_scoring_profile_id_tem_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scales
    ADD CONSTRAINT survey_score_scales_parent_scale_id_scoring_profile_id_tem_fkey FOREIGN KEY (parent_scale_id, scoring_profile_id, template_version_id) REFERENCES surveys.survey_score_scales(id, scoring_profile_id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_score_scales survey_score_scales_scoring_profile_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_score_scales
    ADD CONSTRAINT survey_score_scales_scoring_profile_id_template_version_id_fkey FOREIGN KEY (scoring_profile_id, template_version_id) REFERENCES surveys.survey_scoring_profiles(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_scoring_profiles survey_scoring_profiles_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_scoring_profiles
    ADD CONSTRAINT survey_scoring_profiles_template_version_id_fkey FOREIGN KEY (template_version_id) REFERENCES surveys.survey_template_versions(id) ON DELETE RESTRICT;


--
-- Name: survey_sections survey_sections_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_sections
    ADD CONSTRAINT survey_sections_template_version_id_fkey FOREIGN KEY (template_version_id) REFERENCES surveys.survey_template_versions(id) ON DELETE RESTRICT;


--
-- Name: survey_template_questions survey_template_questions_image_media_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_image_media_id_fkey FOREIGN KEY (image_media_id) REFERENCES surveys.media_assets(id) ON DELETE SET NULL;


--
-- Name: survey_template_questions survey_template_questions_question_type_code_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_question_type_code_fkey FOREIGN KEY (question_type_code) REFERENCES surveys.question_type_registry(code) ON DELETE RESTRICT;


--
-- Name: survey_template_questions survey_template_questions_section_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_section_id_template_version_id_fkey FOREIGN KEY (section_id, template_version_id) REFERENCES surveys.survey_sections(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_template_questions survey_template_questions_source_question_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_source_question_id_fkey FOREIGN KEY (source_question_id) REFERENCES surveys.questions(id) ON DELETE SET NULL;


--
-- Name: survey_template_questions survey_template_questions_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_questions
    ADD CONSTRAINT survey_template_questions_template_version_id_fkey FOREIGN KEY (template_version_id) REFERENCES surveys.survey_template_versions(id) ON DELETE RESTRICT;


--
-- Name: survey_template_versions survey_template_versions_category_code_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_category_code_fkey FOREIGN KEY (category_code) REFERENCES surveys.survey_categories(code) ON DELETE RESTRICT;


--
-- Name: survey_template_versions survey_template_versions_created_by_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_created_by_account_id_fkey FOREIGN KEY (created_by_account_id) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: survey_template_versions survey_template_versions_methodology_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_methodology_version_id_fkey FOREIGN KEY (methodology_version_id) REFERENCES surveys.survey_methodology_versions(id) ON DELETE RESTRICT;


--
-- Name: survey_template_versions survey_template_versions_respondent_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_respondent_fk FOREIGN KEY (respondent_code) REFERENCES surveys.respondent_kinds(code) ON UPDATE CASCADE ON DELETE RESTRICT;


--
-- Name: survey_template_versions survey_template_versions_source_import_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_source_import_id_fkey FOREIGN KEY (source_import_id) REFERENCES surveys.import_sources(id) ON DELETE SET NULL;


--
-- Name: survey_template_versions survey_template_versions_survey_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_template_versions
    ADD CONSTRAINT survey_template_versions_survey_template_id_fkey FOREIGN KEY (survey_template_id) REFERENCES surveys.survey_templates(id) ON DELETE RESTRICT;


--
-- Name: patient_notifications patient_notifications_patient_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.patient_notifications
    ADD CONSTRAINT patient_notifications_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: patient_notifications patient_notifications_survey_template_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.patient_notifications
    ADD CONSTRAINT patient_notifications_survey_template_id_fkey FOREIGN KEY (survey_template_id) REFERENCES surveys.survey_templates(id) ON DELETE SET NULL;


--
-- Name: survey_templates survey_templates_access_level_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_access_level_fk FOREIGN KEY (access_level) REFERENCES surveys.access_levels(code) ON UPDATE CASCADE;


--
-- Name: survey_templates survey_templates_assignment_policy_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_assignment_policy_fk FOREIGN KEY (assignment_policy) REFERENCES surveys.assignment_policies(code) ON UPDATE CASCADE;


--
-- Name: survey_templates survey_templates_category_code_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_category_code_fkey FOREIGN KEY (category_code) REFERENCES surveys.survey_categories(code) ON DELETE RESTRICT;


--
-- Name: survey_templates survey_templates_created_by_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_created_by_account_id_fkey FOREIGN KEY (created_by_account_id) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: survey_templates survey_templates_archived_by_account_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_archived_by_account_id_fkey FOREIGN KEY (archived_by_account_id) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: survey_templates survey_templates_respondent_fk; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_templates
    ADD CONSTRAINT survey_templates_respondent_fk FOREIGN KEY (respondent_code) REFERENCES surveys.respondent_kinds(code) ON UPDATE CASCADE ON DELETE RESTRICT;


--
-- Name: survey_transitions survey_transitions_from_node_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_transitions
    ADD CONSTRAINT survey_transitions_from_node_id_template_version_id_fkey FOREIGN KEY (from_node_id, template_version_id) REFERENCES surveys.survey_flow_nodes(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_transitions survey_transitions_origin_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_transitions
    ADD CONSTRAINT survey_transitions_origin_fkey FOREIGN KEY (origin) REFERENCES surveys.edge_origins(code) ON UPDATE CASCADE;


--
-- Name: survey_transitions survey_transitions_source_option_id_source_question_item_i_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_transitions
    ADD CONSTRAINT survey_transitions_source_option_id_source_question_item_i_fkey FOREIGN KEY (source_option_id, source_question_item_id) REFERENCES surveys.survey_question_options(id, template_question_id) ON DELETE RESTRICT;


--
-- Name: survey_transitions survey_transitions_source_question_item_id_template_versio_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_transitions
    ADD CONSTRAINT survey_transitions_source_question_item_id_template_versio_fkey FOREIGN KEY (source_question_item_id, template_version_id) REFERENCES surveys.survey_template_questions(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_transitions survey_transitions_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_transitions
    ADD CONSTRAINT survey_transitions_template_version_id_fkey FOREIGN KEY (template_version_id) REFERENCES surveys.survey_template_versions(id) ON DELETE RESTRICT;


--
-- Name: survey_transitions survey_transitions_to_node_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_transitions
    ADD CONSTRAINT survey_transitions_to_node_id_template_version_id_fkey FOREIGN KEY (to_node_id, template_version_id) REFERENCES surveys.survey_flow_nodes(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_visibility_rules survey_visibility_rules_target_node_id_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_visibility_rules
    ADD CONSTRAINT survey_visibility_rules_target_node_id_template_version_id_fkey FOREIGN KEY (target_node_id, template_version_id) REFERENCES surveys.survey_flow_nodes(id, template_version_id) ON DELETE RESTRICT;


--
-- Name: survey_visibility_rules survey_visibility_rules_template_version_id_fkey; Type: FK CONSTRAINT; Schema: surveys; Owner: -
--

ALTER TABLE ONLY surveys.survey_visibility_rules
    ADD CONSTRAINT survey_visibility_rules_template_version_id_fkey FOREIGN KEY (template_version_id) REFERENCES surveys.survey_template_versions(id) ON DELETE RESTRICT;


--
-- Name: account_patient_links account_patient_links_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.account_patient_links
    ADD CONSTRAINT account_patient_links_account_id_fkey FOREIGN KEY (account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: account_patient_links account_patient_links_patient_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.account_patient_links
    ADD CONSTRAINT account_patient_links_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE RESTRICT;


--
-- Name: account_roles account_roles_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.account_roles
    ADD CONSTRAINT account_roles_account_id_fkey FOREIGN KEY (account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: admin_audit_log admin_audit_log_actor_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.admin_audit_log
    ADD CONSTRAINT admin_audit_log_actor_account_id_fkey FOREIGN KEY (actor_account_id) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: clinician_hidden_patients clinician_hidden_patients_clinician_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_hidden_patients
    ADD CONSTRAINT clinician_hidden_patients_clinician_account_id_fkey FOREIGN KEY (clinician_account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: clinician_hidden_patients clinician_hidden_patients_patient_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_hidden_patients
    ADD CONSTRAINT clinician_hidden_patients_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: clinician_history clinician_history_clinician_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_history
    ADD CONSTRAINT clinician_history_clinician_account_id_fkey FOREIGN KEY (clinician_account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: clinician_history clinician_history_patient_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_history
    ADD CONSTRAINT clinician_history_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE SET NULL;


--
-- Name: clinician_patients clinician_patients_clinician_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_patients
    ADD CONSTRAINT clinician_patients_clinician_account_id_fkey FOREIGN KEY (clinician_account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: clinician_patients clinician_patients_patient_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_patients
    ADD CONSTRAINT clinician_patients_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: clinician_patients clinician_patients_requested_by_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.clinician_patients
    ADD CONSTRAINT clinician_patients_requested_by_account_id_fkey FOREIGN KEY (requested_by_account_id) REFERENCES users.accounts(id) ON DELETE SET NULL;


--
-- Name: credentials credentials_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.credentials
    ADD CONSTRAINT credentials_account_id_fkey FOREIGN KEY (account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: doctor_profiles doctor_profiles_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.doctor_profiles
    ADD CONSTRAINT doctor_profiles_account_id_fkey FOREIGN KEY (account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- Name: patient_diseases patient_diseases_patient_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.patient_diseases
    ADD CONSTRAINT patient_diseases_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: patient_medications patient_medications_patient_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.patient_medications
    ADD CONSTRAINT patient_medications_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: patient_profiles patient_profiles_patient_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.patient_profiles
    ADD CONSTRAINT patient_profiles_patient_id_fkey FOREIGN KEY (patient_id) REFERENCES users.users(id) ON DELETE CASCADE;


--
-- Name: sessions sessions_account_id_fkey; Type: FK CONSTRAINT; Schema: users; Owner: -
--

ALTER TABLE ONLY users.sessions
    ADD CONSTRAINT sessions_account_id_fkey FOREIGN KEY (account_id) REFERENCES users.accounts(id) ON DELETE CASCADE;


--
-- PostgreSQL database dump complete
--


