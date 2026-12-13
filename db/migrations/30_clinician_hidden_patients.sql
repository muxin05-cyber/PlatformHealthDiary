-- 30_clinician_hidden_patients.sql
-- «Скрытые пациенты» врача: пациент убирается из списка кабинета этого врача.
--
-- Кабинет врача показывает всех пациентов всем врачам (осознанное решение:
-- пациенты не «принадлежат» врачу). Но список быстро становится длинным, и
-- разовые/завершённые наблюдения в нём мешают. Скрытие — это личная
-- настройка отображения, а не запрет: у пациента остаются прохождения,
-- ответы, заметки, а другой врач по-прежнему видит его в своём списке.
--
-- Что создаёт миграция:
--
-- 1. users.clinician_hidden_patients — одна строка на пару
--    «врач + пациент». Первичный ключ по паре даёт идемпотентность
--    скрытия (повторный POST не создаёт вторую строку, ON CONFLICT DO
--    NOTHING). clinician_account_id — users.accounts.id аккаунта врача
--    (кабинет работает с аккаунтами), patient_id — users.users.id пациента
--    (прохождения, ответы и профиль пациента привязаны к users.users).
--
-- 2. idx_hidden_patients_clinician — индекс по clinician_account_id.
--    Хотя префикс первичного ключа (clinician_account_id, patient_id) его
--    покрывает, индекс объявлен отдельно: фильтр «скрытые этого врача»
--    используется в списке пациентов и в аналитике, и явный индекс не
--    зависит от того, что кто-то расширит первичный ключ.
--
-- Каскады: удаление аккаунта врача убирает его скрытия (ON DELETE CASCADE);
-- удаление пациента (users.users) — тоже: скрывать нечего.
--
-- Данные миграция не переписывает: новых колонок у существующих таблиц нет,
-- вьюхи и функции не меняются. Другие врачи, как и раньше, видят пациента:
-- фильтр всегда ограничен clinician_account_id текущего врача.
--
-- Миграция идемпотентна: CREATE TABLE IF NOT EXISTS + CREATE INDEX IF NOT
-- EXISTS, повторное применение ничего не меняет.

BEGIN;

CREATE TABLE IF NOT EXISTS users.clinician_hidden_patients (
    clinician_account_id uuid NOT NULL
        REFERENCES users.accounts(id) ON DELETE CASCADE,
    patient_id uuid NOT NULL
        REFERENCES users.users(id) ON DELETE CASCADE,
    hidden_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (clinician_account_id, patient_id)
);

CREATE INDEX IF NOT EXISTS idx_hidden_patients_clinician
    ON users.clinician_hidden_patients(clinician_account_id);

COMMENT ON TABLE users.clinician_hidden_patients IS
    'Скрытые врачом пациенты: личная настройка списка кабинета. Скрытие не отбирает доступ — прохождения, ответы и заметки остаются, другой врач видит пациента.';

COMMENT ON COLUMN users.clinician_hidden_patients.clinician_account_id IS
    'users.accounts.id врача, скрывшего пациента; удаление аккаунта убирает и скрытия (ON DELETE CASCADE).';

COMMENT ON COLUMN users.clinician_hidden_patients.patient_id IS
    'users.users.id пациента; FK на patients-таблицу users.users, удаление пациента убирает скрытие.';

COMMENT ON COLUMN users.clinician_hidden_patients.hidden_at IS
    'Когда пациент скрыт: время последнего скрытия (при повторном POST строка не меняется).';

COMMIT;
