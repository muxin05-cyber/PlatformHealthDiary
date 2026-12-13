-- 35_adaptive_repeat.sql
-- Адаптивные повторные прохождения опроса (запрос врачей).
--
-- Идея режима: первое прохождение опроса пациентом — полный набор
-- вопросов. Следующие прохождения до истечения цикла — только вопросы,
-- по которым в последнем ПОЛНОМ прохождении был низкий балл. Когда с
-- последнего полного прохождения прошло не меньше repeat_cycle_days
-- дней, снова проводится полное прохождение, и набор «слабых» вопросов
-- пересчитывается по нему.
--
-- Что делает миграция:
--
-- 1. surveys.survey_templates — настройки режима. Хранятся на шаблоне, а
--    не в definition версии:
--      * режим — свойство опроса целиком (как assignment_policy и
--        respondent_code), а не отдельной редакции: после публикации
--        новой версии расписание пациента продолжает работать по тем же
--        правилам;
--      * генератор прохождений читает шаблон и так (JOIN в одном запросе
--        с назначением), отдельного чтения definition ему не нужно;
--      * definition — контракт конструктора: дописывать туда ключи без
--        правки клиента значит менять формат молча (в этом репозитории
--        так делать нельзя, см. AGENTS.md).
--
--    repeat_mode            'standard' | 'adaptive';
--                           'standard' (по умолчанию) — поведение до
--                           миграции: каждое прохождение полное.
--    repeat_cycle_days      через сколько дней повторять полное
--                           прохождение (1..365), по умолчанию 7;
--    repeat_low_score_percent  порог «низкого» балла в процентах от
--                           максимума вопроса (1..100), по умолчанию 50.
--                           Вопрос считается слабым, если его балл
--                           СТРОГО ниже порога.
--
-- 2. surveys.survey_instances.repeat_type — тип прохождения:
--      'full'    — полный набор вопросов (по умолчанию, все прежние
--                  строки получают его значением по умолчанию);
--      'focused' — короткий набор «слабых» вопросов.
--    Это и признак для пациентского/врачебного API, и основание
--    воспроизводимости алгоритма: «последнее полное прохождение»
--    ищется по repeat_type = 'full', а не угадывается по числу вопросов
--    (у опроса с ветвлением и у опроса из одного вопроса это совпадало
--    бы с коротким прохождением).
--
-- 3. Индекс surveys.idx_instances_repeat_full — под запрос «последнее
--    завершённое полное прохождение этого пациента по этому шаблону». Он
--    выполняется
--    при каждом создании прохождения (генератор расписания), и без
--    индекса это был бы скан всех прохождений пациента по шаблону.
--    Индекс частичный: нужны только полные завершённые строки, прочие
--    в поиске не участвуют.
--
-- Чего миграция НЕ делает:
--   * не меняет существующие прохождения: все старые строки — 'full'
--     (значение по умолчанию), поведение списков, статистики и кабинета
--     не меняется;
--   * не включает режим ни одному опросу: по умолчанию 'standard';
--   * не трогает прохождения «на приёме» (ensureInstance врача): форма
--     врача обязана содержать полный набор вопросов.
--
-- Миграция идемпотентна: ADD COLUMN IF NOT EXISTS, CREATE INDEX IF NOT
-- EXISTS, ограничения добавляются только при отсутствии по имени в
-- pg_constraint. Повторный прогон ничего не меняет.

BEGIN;
SELECT surveys.assert_base_schema();

-- ── 1. Настройки режима на шаблоне ─────────────────────────────────────────

ALTER TABLE surveys.survey_templates
    ADD COLUMN IF NOT EXISTS repeat_mode text NOT NULL DEFAULT 'standard',
    ADD COLUMN IF NOT EXISTS repeat_cycle_days integer NOT NULL DEFAULT 7,
    ADD COLUMN IF NOT EXISTS repeat_low_score_percent integer NOT NULL DEFAULT 50;

DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'surveys.survey_templates'::regclass
           AND c.conname = 'survey_templates_repeat_mode_check'
    ) THEN
        ALTER TABLE surveys.survey_templates
            ADD CONSTRAINT survey_templates_repeat_mode_check
            CHECK (repeat_mode IN ('standard', 'adaptive'));
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'surveys.survey_templates'::regclass
           AND c.conname = 'survey_templates_repeat_cycle_days_check'
    ) THEN
        ALTER TABLE surveys.survey_templates
            ADD CONSTRAINT survey_templates_repeat_cycle_days_check
            CHECK (repeat_cycle_days BETWEEN 1 AND 365);
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'surveys.survey_templates'::regclass
           AND c.conname = 'survey_templates_repeat_low_score_percent_check'
    ) THEN
        ALTER TABLE surveys.survey_templates
            ADD CONSTRAINT survey_templates_repeat_low_score_percent_check
            CHECK (repeat_low_score_percent BETWEEN 1 AND 100);
    END IF;
END $do$;

COMMENT ON COLUMN surveys.survey_templates.repeat_mode IS
    'Режим повторных прохождений: standard — каждое прохождение полное (поведение до миграции 35); '
    'adaptive — после полного прохождения следующие короткие, только по «слабым» вопросам, '
    'а раз в repeat_cycle_days — снова полное (CHECK survey_templates_repeat_mode_check).';

COMMENT ON COLUMN surveys.survey_templates.repeat_cycle_days IS
    'Через сколько дней после последнего завершённого полного прохождения повторять полное '
    'прохождение в режиме adaptive (1..365, по умолчанию 7). Считается от completed_at (или '
    'started_at, если completed_at пуст) последнего прохождения с repeat_type = ''full''.';

COMMENT ON COLUMN surveys.survey_templates.repeat_low_score_percent IS
    'Порог «низкого» балла в процентах от максимума вопроса (1..100, по умолчанию 50). '
    'Вопрос попадает в короткое прохождение, если его балл в последнем полном прохождении '
    'СТРОГО ниже порога. Вопрос без настроенной шкалы/балла слабым не считается.';

-- ── 2. Тип прохождения ─────────────────────────────────────────────────────

ALTER TABLE surveys.survey_instances
    ADD COLUMN IF NOT EXISTS repeat_type text NOT NULL DEFAULT 'full';

DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'surveys.survey_instances'::regclass
           AND c.conname = 'survey_instances_repeat_type_check'
    ) THEN
        ALTER TABLE surveys.survey_instances
            ADD CONSTRAINT survey_instances_repeat_type_check
            CHECK (repeat_type IN ('full', 'focused'));
    END IF;
END $do$;

COMMENT ON COLUMN surveys.survey_instances.repeat_type IS
    'Тип прохождения: full — полный набор вопросов (значение по умолчанию, все строки до миграции 35); '
    'focused — короткий набор «слабых» вопросов адаптивного режима. По full ищется «последнее полное '
    'прохождение» (CHECK survey_instances_repeat_type_check).';

-- ── 3. Индекс под поиск последнего полного прохождения ─────────────────────

CREATE INDEX IF NOT EXISTS idx_instances_repeat_full
    ON surveys.survey_instances (user_id, template_id, started_at DESC)
    WHERE repeat_type = 'full' AND status = 'completed';

COMMENT ON INDEX surveys.idx_instances_repeat_full IS
    'Последнее завершённое полное прохождение пациента по шаблону: выбор адаптивного режима '
    'при создании прохождения. Частичный — только full/completed.';

COMMIT;
