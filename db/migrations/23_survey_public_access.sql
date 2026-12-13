-- 23_survey_public_access.sql
-- Новая модель доступа к опросу: два уровня (public/closed), публичный
-- 6-значный ID, доступ врача по коду (grant) и избранное врача.
--
-- Было (v170): четыре уровня (all / assigned / link / private), плюс legacy
-- organization / groups; каталог — только all; коды — только link; врач
-- назначал любой опубликованный опрос. Продукт свел уровни к двум:
--
--   public  — виден в поиске всем, пациент добавляет себе сам;
--   closed  — в поиске по названию/врачу не виден, открывается точным
--             6-значным public_id + кодом доступа (код выдаёт владелец).
--
-- Что делает миграция:
--
-- 1. public_id — публичный идентификатор опроса: integer, unique, not null,
--    default nextval. Последовательность начинается с 111111, поэтому
--    первые опросы получают 111111, 111112, 111113… Существующие строки
--    нумеруются по created_at, id — демо-опрос «Демо: сон и самочувствие»
--    получает 111111. После нумерации последовательность выставляется за
--    максимумом. При исчерпании 999999 нумерация продолжается 7 знаками
--    (1000000, 1000001…): integer вмещает до 2147483647, practically
--    недостижимо.
--
-- 2. Уровни доступа: в реестр surveys.access_levels добавляются public и
--    closed («Публичный», «Закрытый»), затем шаблоны мигрируют: all →
--    public, всё остальное (assigned / link / private / organization /
--    groups) → closed. Старые строки реестра НЕ удаляются: на них смотрит
--    FK survey_templates_access_level_fk, и удаление сломало бы старые
--    бэкапы/снимки. Они помечаются is_legacy = true, is_active = false —
--    писать их больше нельзя, читать (исторический дамп) можно.
--    DEFAULT колонки меняется с 'assigned' на 'closed': «не задано» —
--    закрытый, а не публичный.
--
-- 3. Ограничение survey_templates_access_level_check: новые значения в
--    шаблонах — только public/closed. Молчаливая запись legacy-значения
--    ловится на уровне БД, а не только сервисом.
--
-- 4. clinician_survey_grants — постоянный доступ врача к закрытому опросу,
--    полученный вводом кода. Код при этом не расходуется (used_count не
--    растёт): grant создаётся один раз (PRIMARY KEY (account_id,
--    template_id)) и используется при назначении опроса пациенту.
--    source_code_id — каким кодом выдан доступ (для разбора, ON DELETE SET
--    NULL: отзыв/удаление кода доступ не отбирает).
--
-- 5. clinician_favorites — избранные опросы врача: серверный список
--    доступных опубликованных опросов для быстрого назначения.
--
-- Миграция идемпотентна: повторное применение ничего не меняет (колонка и
-- последовательность — IF NOT EXISTS, нумерация — только для public_id IS
-- NULL, строки реестра — ON CONFLICT, ограничение — проверка в pg_constraint).

BEGIN;

-- ── 1. Публичный 6-значный ID ────────────────────────────────────────────────

CREATE SEQUENCE IF NOT EXISTS surveys.survey_public_id_seq
    AS integer
    START WITH 111111
    INCREMENT BY 1
    MINVALUE 111111
    NO MAXVALUE
    CACHE 1;

COMMENT ON SEQUENCE surveys.survey_public_id_seq IS
    'Публичные ID опросов: первый = 111111. После 999999 нумерация продолжается 7 знаками.';

ALTER TABLE surveys.survey_templates
    ADD COLUMN IF NOT EXISTS public_id integer;

-- Существующие строки — по порядку создания: демо-опрос получает 111111.
WITH numbered AS (
    SELECT id,
           111110 + row_number() OVER (ORDER BY created_at, id) AS public_id
      FROM surveys.survey_templates
     WHERE public_id IS NULL
)
UPDATE surveys.survey_templates t
   SET public_id = n.public_id
  FROM numbered n
 WHERE t.id = n.id;

ALTER TABLE surveys.survey_templates
    ALTER COLUMN public_id SET DEFAULT nextval('surveys.survey_public_id_seq');

ALTER TABLE surveys.survey_templates
    ALTER COLUMN public_id SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conrelid = 'surveys.survey_templates'::regclass
           AND conname = 'survey_templates_public_id_key'
    ) AND NOT EXISTS (
        SELECT 1 FROM pg_indexes
         WHERE schemaname = 'surveys'
           AND tablename = 'survey_templates'
           AND indexname = 'survey_templates_public_id_key'
    ) THEN
        ALTER TABLE surveys.survey_templates
            ADD CONSTRAINT survey_templates_public_id_key UNIQUE (public_id);
    END IF;
END $$;

ALTER SEQUENCE surveys.survey_public_id_seq
    OWNED BY surveys.survey_templates.public_id;

COMMENT ON COLUMN surveys.survey_templates.public_id IS
    'Публичный 6-значный ID опроса (111111…): не меняется, ищется точным совпадением';

-- Следующий ID — за максимумом уже выданных. На пустой базе
-- setval(111111, is_called = false) отдаёт 111111 первым, на непустой —
-- setval(max, is_called = true) отдаёт max + 1.
SELECT setval(
        'surveys.survey_public_id_seq',
        coalesce((SELECT max(public_id) FROM surveys.survey_templates), 111111),
        (SELECT count(*) FROM surveys.survey_templates) > 0
);

-- ── 2. Два уровня доступа вместо четырёх ─────────────────────────────────────

INSERT INTO surveys.access_levels (code, display_name, is_legacy, is_active)
VALUES ('public', 'Публичный', false, true),
       ('closed', 'Закрытый', false, true)
ON CONFLICT (code) DO UPDATE
    SET display_name = EXCLUDED.display_name,
        is_legacy = false,
        is_active = true;

-- all → public (общий каталог), всё остальное → closed (по коду/назначению).
UPDATE surveys.survey_templates SET access_level = 'public' WHERE access_level = 'all';
UPDATE surveys.survey_templates SET access_level = 'closed'
 WHERE access_level NOT IN ('public', 'closed');

-- Legacy-строки реестра остаются ради FK, но новые значения не пишутся.
UPDATE surveys.access_levels
   SET is_legacy = true,
       is_active = false
 WHERE code IN ('all', 'assigned', 'link', 'private', 'organization', 'groups');

UPDATE surveys.access_levels SET is_legacy = false, is_active = true
 WHERE code IN ('public', 'closed');

ALTER TABLE surveys.survey_templates
    ALTER COLUMN access_level SET DEFAULT 'closed';

COMMENT ON TABLE surveys.access_levels IS
    'Уровни доступа: public («Публичный») и closed («Закрытый»). all/assigned/link/private/organization/groups — legacy с v176: is_legacy = true, is_active = false, только чтение старых дампов.';

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conrelid = 'surveys.survey_templates'::regclass
           AND conname = 'survey_templates_access_level_check'
    ) THEN
        ALTER TABLE surveys.survey_templates
            ADD CONSTRAINT survey_templates_access_level_check
            CHECK (access_level IN ('public', 'closed'));
    END IF;
END $$;

-- ── 3. Доступ врача к закрытому опросу по коду (grant) ───────────────────────

CREATE TABLE IF NOT EXISTS surveys.clinician_survey_grants (
    account_id uuid NOT NULL REFERENCES users.accounts(id) ON DELETE CASCADE,
    template_id uuid NOT NULL REFERENCES surveys.survey_templates(id) ON DELETE CASCADE,
    granted_at timestamptz NOT NULL DEFAULT now(),
    source_code_id uuid REFERENCES surveys.survey_access_codes(id) ON DELETE SET NULL,
    PRIMARY KEY (account_id, template_id)
);

CREATE INDEX IF NOT EXISTS idx_clinician_grants_template
    ON surveys.clinician_survey_grants(template_id);

COMMENT ON TABLE surveys.clinician_survey_grants IS
    'Постоянный доступ врача к закрытому опросу, полученный вводом кода (код не расходуется)';

COMMENT ON COLUMN surveys.clinician_survey_grants.source_code_id IS
    'Код, которым выдан доступ; удаление/отзыв кода доступ не отбирает';

-- ── 4. Избранное врача ───────────────────────────────────────────────────────

CREATE TABLE IF NOT EXISTS surveys.clinician_favorites (
    account_id uuid NOT NULL REFERENCES users.accounts(id) ON DELETE CASCADE,
    template_id uuid NOT NULL REFERENCES surveys.survey_templates(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (account_id, template_id)
);

CREATE INDEX IF NOT EXISTS idx_clinician_favorites_template
    ON surveys.clinician_favorites(template_id);

COMMENT ON TABLE surveys.clinician_favorites IS
    'Избранные опросы врача: серверный список для быстрого назначения';

-- ── 5. Индексы поиска ───────────────────────────────────────────────────────
-- public_id уже уникален (survey_templates_public_id_key) — точный поиск по
-- ID идёт по этому индексу. Остальное — отбор «публичные + архив» и любимый
-- разрез пациента; created_by_account_id индексирован с базовых миграций.

CREATE INDEX IF NOT EXISTS idx_survey_templates_access_active
    ON surveys.survey_templates(access_level, is_archived);

CREATE INDEX IF NOT EXISTS idx_survey_templates_title_lower
    ON surveys.survey_templates(lower(title));

COMMIT;
