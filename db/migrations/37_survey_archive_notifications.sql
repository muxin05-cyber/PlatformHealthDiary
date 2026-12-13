-- 37_survey_archive_notifications.sql
-- Удаление опроса врачом — «остановка» с причиной и уведомлением пациентов.
--
-- Раньше DELETE /api/constructor/surveys/{templateId} только ставил
-- surveys.survey_templates.is_archived = true: опрос исчезал из списков, но
-- пациенты продолжали видеть назначение в «Моих опросах», открытые
-- прохождения оставались «активными», а сам факт остановки нигде не был
-- записан. Теперь удаление — это остановка: у шаблона появляются дата, автор
-- и причина архивации, а пациентам, которых она касается, создаётся строка
-- уведомления.
--
-- Что делает миграция:
--
-- 1. surveys.survey_templates — след архивации:
--      archived_at              когда врач остановил опрос (now() сервера);
--      archive_reason           причина, текст врача (обязателен в API,
--                               минимум 3 символа, длиннее 500 обрезается
--                               сервером — колонка text без CHECK);
--      archived_by_account_id   кто остановил, users.accounts(id).
--                               ON DELETE SET NULL — как у
--                               created_by_account_id: удаление аккаунта врача
--                               не отменяет уже случившуюся остановку и не
--                               мешает удалить аккаунт (миграция 34, панель
--                               супер-администратора жёстко удаляет людей).
--
--    Колонки NULL-able: архивные шаблоны, архивированные до миграции, не
--    имеют ни даты, ни причины, и это честнее выдуманного значения.
--
-- 2. surveys.survey_assignments.ended_at — когда назначение фактически
--    прекращено (остановка опроса или отказ пациента), серверное now().
--    Отдельно от ends_at: ends_at — плановая дата окончания от врача.
--    При остановке опроса пишется вместе с is_active = false и повторно
--    не перезаписывается (coalesce): первое прекращение — факт.
--
-- 3. surveys.patient_notifications — уведомления пациенту (лента пациента,
--    GET /api/notifications):
--      id                 bigserial: стабильный порядок в ленте;
--      patient_id         users.users(id), ON DELETE CASCADE — уведомление
--                         не переживает своего адресата;
--      survey_template_id surveys.survey_templates(id), ON DELETE SET NULL —
--                         ссылка на опрос необязательна (в будущем возможны
--                         уведомления без опроса), а жёсткое удаление
--                         шаблона из панели не должно упираться в FK;
--      kind               вид уведомления; CHECK пока один: survey_archived.
--                         CHECK, а не FK на справочник: набор видов растёт
--                         из кода, отдельный словарь пришлось бы наполнять
--                         патчами;
--      title/body         готовый к показу текст (по-русски), поэтому
--                         приложение не собирает его на клиенте: web и
--                         mobile показывают строку как есть;
--      reason             причина остановки в момент уведомления (снимок:
--                         шаблон могут архивировать повторно или причину
--                         потом поправить);
--      created_at         серверное время, лента читается по убыванию;
--      read_at            когда прочитано; NULL — непрочитано.
--
-- 4. Индексы:
--      idx_patient_notifications_patient_created
--          (patient_id, created_at DESC) — «мои уведомления, новые сверху»
--          это единственный запрос ленты; без индекса он сортировал бы все
--          уведомления всех пациентов;
--      idx_patient_notifications_patient_unread
--          (patient_id) WHERE read_at IS NULL — счётчик непрочитанных
--          (GET /api/notifications → unread) и «отметить всё прочитанным».
--          Частичный: непрочитанных обычно единицы, полный индекс тратил бы
--          место на уже прочитанные строки.
--
-- Чего миграция НЕ делает:
--   * не архивирует ни один шаблон и не пишет ни одного уведомления —
--     данные меняет приложение (SurveyPublicationService.archive), здесь
--     только схема;
--   * не меняет данные назначений и прохождений: их состояние меняет тот же
--     DELETE в одной транзакции (survey_assignments.is_active = false и
--     ended_at, survey_instances.status = 'abandoned'); здесь у назначений
--     появляется только колонка ended_at;
--   * не переписывает definition версий и историю ответов — удаление
--     остаётся мягким.
--
-- Миграция идемпотентна: ADD COLUMN IF NOT EXISTS, CREATE TABLE/INDEX
-- IF NOT EXISTS, FK добавляется только при отсутствии по имени в
-- pg_constraint. Повторный прогон ничего не меняет.

BEGIN;

-- ── 1. След архивации на шаблоне ───────────────────────────────────────────

ALTER TABLE surveys.survey_templates
    ADD COLUMN IF NOT EXISTS archived_at timestamp with time zone,
    ADD COLUMN IF NOT EXISTS archive_reason text,
    ADD COLUMN IF NOT EXISTS archived_by_account_id uuid;

DO $do$
BEGIN
    IF NOT EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'surveys.survey_templates'::regclass
           AND c.conname = 'survey_templates_archived_by_account_id_fkey'
    ) THEN
        ALTER TABLE surveys.survey_templates
            ADD CONSTRAINT survey_templates_archived_by_account_id_fkey
            FOREIGN KEY (archived_by_account_id)
            REFERENCES users.accounts(id) ON DELETE SET NULL;
    END IF;
END $do$;

COMMENT ON COLUMN surveys.survey_templates.archived_at IS
    'Когда врач остановил (архивировал) опрос — серверное now(). NULL у шаблонов, '
    'архивированных до миграции 37: выдумывать дату нельзя.';

COMMENT ON COLUMN surveys.survey_templates.archive_reason IS
    'Причина остановки опроса — текст врача. В API обязателен (минимум 3 символа, '
    'длиннее 500 обрезается сервером), поэтому CHECK длины здесь нет: колонка хранит '
    'то, что реально показали пациенту в уведомлении.';

COMMENT ON COLUMN surveys.survey_templates.archived_by_account_id IS
    'Кто остановил опрос: users.accounts.id врача. ON DELETE SET NULL, как у '
    'created_by_account_id: удаление аккаунта не отменяет остановку и не блокирует '
    'жёсткое удаление пользователя из панели.';

-- ── 2. Фактическое окончание назначения ────────────────────────────────────

-- survey_assignments.ends_at — плановая дата окончания, которую задаёт врач.
-- Остановка опроса — другое событие: назначение гасится прямо сейчас, и это
-- время надо помнить отдельно от плана (по нему видно, что опрос остановили,
-- а не что у назначения истёк срок).
ALTER TABLE surveys.survey_assignments
    ADD COLUMN IF NOT EXISTS ended_at timestamp with time zone;

COMMENT ON COLUMN surveys.survey_assignments.ended_at IS
    'Когда назначение фактически прекращено (остановка опроса врачом или отказ пациента), '
    'серверное now(). NULL — назначение ещё не прекращалось. Отличие от ends_at: ends_at — '
    'плановая дата окончания, заданная врачом; ended_at — факт. Гасится вместе с '
    'is_active = false и не перезаписывается повторно (coalesce).';

-- ── 3. Уведомления пациенту ────────────────────────────────────────────────

CREATE TABLE IF NOT EXISTS surveys.patient_notifications (
    id bigserial PRIMARY KEY,
    patient_id uuid NOT NULL REFERENCES users.users(id) ON DELETE CASCADE,
    survey_template_id uuid REFERENCES surveys.survey_templates(id) ON DELETE SET NULL,
    kind text NOT NULL,
    title text NOT NULL,
    body text NOT NULL,
    reason text,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    read_at timestamp with time zone,
    CONSTRAINT patient_notifications_kind_check CHECK (kind IN ('survey_archived'))
);

COMMENT ON TABLE surveys.patient_notifications IS
    'Уведомления пациенту (лента пациента, GET /api/notifications): строка — готовый '
    'к показу текст, клиент его не собирает. Сейчас создаются остановкой опроса врачом '
    '(kind = survey_archived).';

COMMENT ON COLUMN surveys.patient_notifications.patient_id IS
    'Адресат — users.users.id. ON DELETE CASCADE: уведомление не переживает пациента.';

COMMENT ON COLUMN surveys.patient_notifications.survey_template_id IS
    'Опрос, о котором уведомление. ON DELETE SET NULL: жёсткое удаление шаблона из '
    'панели не должно упираться во внешний ключ, а уведомление остаётся с текстом.';

COMMENT ON COLUMN surveys.patient_notifications.kind IS
    'Вид уведомления; пока единственный — survey_archived (CHECK '
    'patient_notifications_kind_check). Словарь-таблица не заводится: набор видов растёт из кода.';

COMMENT ON COLUMN surveys.patient_notifications.title IS
    'Заголовок для показа как есть (по-русски), например «Опрос остановлен».';

COMMENT ON COLUMN surveys.patient_notifications.body IS
    'Тело для показа как есть: «Врач остановил прохождение опроса «<название>». Причина: <reason>».';

COMMENT ON COLUMN surveys.patient_notifications.reason IS
    'Причина остановки на момент уведомления (снимок текста врача).';

COMMENT ON COLUMN surveys.patient_notifications.created_at IS
    'Когда уведомление создано (серверное now()); лента читается по убыванию.';

COMMENT ON COLUMN surveys.patient_notifications.read_at IS
    'Когда пациент прочитал; NULL — непрочитано. Отметка идемпотентна: повторное '
    'POST /api/notifications/{id}/read не перезаписывает время первого прочтения.';

-- ── 4. Индексы под ленту и счётчик непрочитанных ───────────────────────────

CREATE INDEX IF NOT EXISTS idx_patient_notifications_patient_created
    ON surveys.patient_notifications (patient_id, created_at DESC);

COMMENT ON INDEX surveys.idx_patient_notifications_patient_created IS
    'Лента пациента GET /api/notifications: выборка «мои уведомления, новые сверху» '
    'без скана и сортировки всех уведомлений.';

CREATE INDEX IF NOT EXISTS idx_patient_notifications_patient_unread
    ON surveys.patient_notifications (patient_id)
    WHERE read_at IS NULL;

COMMENT ON INDEX surveys.idx_patient_notifications_patient_unread IS
    'Счётчик непрочитанных (unread в GET /api/notifications) и «отметить всё '
    'прочитанным»: частичный — только непрочитанные строки.';

COMMIT;
