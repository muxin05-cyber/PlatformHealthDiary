-- 36_audit_repeat_indexes.sql
-- Два индекса, которых недоставало после миграций 34–35 (аудит P1-3, P2-6).
--
-- Что делает миграция:
--
-- 1. users.idx_admin_audit_actor — индекс на admin_audit_log(actor_account_id).
--    Внешний ключ actor_account_id → users.accounts(id) объявлен с
--    ON DELETE SET NULL: при удалении аккаунта PostgreSQL обязан найти все
--    строки журнала, ссылающиеся на него, и обнулить их. Без индекса это
--    последовательный скан всего журнала, а он растёт с каждым входом в
--    панель и каждым удалением пользователя. По этому же полю фильтрует
--    аудит «кто что делал», если такой фильтр появится в панели.
--
-- 2. surveys.idx_instances_repeat_completed — индекс под запрос «последнее
--    завершённое полное прохождение этого пациента по этому шаблону».
--    Его выполняет SurveyRepeatSelector при каждом создании прохождения;
--    запрос свёрнут в один JOIN LATERAL, а индекс ограничивает набор
--    строками нужного пациента/шаблона с repeat_type = 'full' и
--    status = 'completed' и упорядочивает их по completed_at DESC.
--
--    Индекс миграции 35 (idx_instances_repeat_full, сортировка по
--    started_at DESC) заменяется этим: ведущие колонки и предикат у них
--    одинаковые, и держать оба — платить двойной ценой записи за один и тот
--    же поиск. Старый индекс удаляется ПОСЛЕ создания нового, в одной
--    транзакции: окна без индекса нет.
--
--    Порядок в самом запросе остаётся по COALESCE(completed_at, started_at):
--    у статуса 'completed' поле completed_at всё же может быть пустым
--    (миграция 35 это учитывает), и «последнее полное» для такой строки
--    считается по started_at. Индекс сужает набор строк; сортируются
--    единицы строк одного пациента.
--
-- Чего миграция не делает:
--   * не меняет данные и не трогает колонки — только индексы;
--   * не добавляет новых таблиц: обе уже есть в миграциях 34 и 35.
--
-- Миграция идемпотентна: CREATE INDEX IF NOT EXISTS, DROP INDEX IF EXISTS,
-- комментарии можно выполнять повторно. Повторный прогон ничего не меняет.

BEGIN;

-- ── 1. Журнал панели: FK actor_account_id (ON DELETE SET NULL) ─────────────

CREATE INDEX IF NOT EXISTS idx_admin_audit_actor
    ON users.admin_audit_log (actor_account_id);

COMMENT ON INDEX users.idx_admin_audit_actor IS
    'Поиск строк журнала по actor_account_id: ON DELETE SET NULL при удалении аккаунта '
    'и фильтр «кто выполнял действия» без скана всего журнала.';

-- ── 2. Последнее завершённое полное прохождение пациента по шаблону ────────

CREATE INDEX IF NOT EXISTS idx_instances_repeat_completed
    ON surveys.survey_instances (user_id, template_id, completed_at DESC)
    WHERE repeat_type = 'full' AND status = 'completed';

COMMENT ON INDEX surveys.idx_instances_repeat_completed IS
    'Последнее завершённое полное прохождение пациента по шаблону: выбор адаптивного '
    'режима при создании прохождения (SurveyRepeatSelector). Частичный — только '
    'full/completed; упорядочен по completed_at DESC.';

-- Индекс миграции 35 дублировал бы новый по ведущим колонкам и предикату.
DROP INDEX IF EXISTS surveys.idx_instances_repeat_full;

COMMIT;
