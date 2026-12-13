-- 33_clinician_history_survey_removed.sql
-- Новый тип события ленты кабинета врача: survey_removed.
--
-- Пациент удалил (отменил) опрос из «Моих опросов»
-- (DELETE /api/surveys/{templateId}/assignment → AssignmentService.removeOwnAssignment).
-- Кабинет аналитика показывает это в блоке новостей как «пациент отменил
-- прохождение опроса», поэтому событие идёт в ту же ленту
-- users.clinician_history, что и patient_added / patient_removed /
-- patient_restored / note_added / survey_completed (миграция 31).
--
-- Миграция 31 создала CHECK clinician_history_event_type_check на пять
-- значений. Запись survey_removed нарушала бы ограничение, поэтому CHECK
-- пересоздаётся с тем же именем и полным набором типов: пять прежних +
-- survey_removed. Набор обязан совпадать с константами
-- ClinicianHistoryService и описанием ClinicianHistoryEventDto.
--
-- Что миграция делает:
--   1. удаляет существующее ограничение clinician_history_event_type_check
--      (DROP CONSTRAINT, только если оно есть);
--   2. добавляет его заново с новым списком типов.
-- PostgreSQL не умеет дополнять CHECK на месте: ALTER CONSTRAINT меняет
-- только отложенность (NOT VALID/DEFERRABLE), а не выражение, поэтому
-- ограничение пересоздаётся. Существующие строки проверку проходят: набор
-- типов только расширяется.
--
-- Чего миграция НЕ делает:
--   * не меняет таблицу, индексы, вьюхи и данные — событий survey_removed
--     задним числом не появляется: история удалений до миграции не
--     восстанавливается;
--   * не трогает users.clinician_patients и users.clinician_hidden_patients.
--
-- Миграция идемпотентна: наличие ограничения проверяется по pg_constraint,
-- DROP идёт с IF EXISTS, поэтому повторное применение ничего не меняет и не
-- падает (ограничение просто пересоздаётся с тем же определением).

BEGIN;

DO $do$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM pg_catalog.pg_constraint c
         WHERE c.conrelid = 'users.clinician_history'::regclass
           AND c.conname = 'clinician_history_event_type_check'
    ) THEN
        ALTER TABLE users.clinician_history
            DROP CONSTRAINT IF EXISTS clinician_history_event_type_check;
    END IF;

    ALTER TABLE users.clinician_history
        ADD CONSTRAINT clinician_history_event_type_check
        CHECK (event_type IN (
            'patient_added',
            'patient_removed',
            'patient_restored',
            'note_added',
            'survey_completed',
            'survey_removed'
        ));
END $do$;

COMMENT ON COLUMN users.clinician_history.event_type IS
    'patient_added | patient_removed | patient_restored | note_added | survey_completed | survey_removed (CHECK clinician_history_event_type_check).';

COMMENT ON TABLE users.clinician_history IS
    'Лента событий кабинета врача: пациент добавлен/убран/восстановлен, добавлена заметка, пройден опрос, пациент отменил опрос. Событие переживает пациента (patient_id → NULL), имя фиксируется в details.displayName.';

COMMIT;
