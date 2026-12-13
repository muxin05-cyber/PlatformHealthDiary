-- ============================================================
-- HealthDiary · часть 09 из 14 — ссылки формул на вопросы
-- Формула хранится текстом (Q1 + Q2*0.5), а её ссылки — строками,
-- привязанными к question_code. Удаление/переименование вопроса ловится
-- на уровне БД, а не в момент расчёта.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

CREATE TABLE IF NOT EXISTS surveys.formula_refs (
  id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_kind           TEXT NOT NULL,     -- profile | scale | scale_item | cutoff
  owner_id             UUID NOT NULL,
  question_code        TEXT NOT NULL,     -- Q1, Q2 — как в тексте формулы
  template_question_id UUID NOT NULL,
  template_version_id  UUID NOT NULL,
  created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (owner_kind, owner_id, question_code),
  FOREIGN KEY (template_question_id, template_version_id)
      REFERENCES surveys.survey_template_questions (id, template_version_id)
      ON DELETE CASCADE
);
COMMENT ON TABLE surveys.formula_refs IS
  'Развёрнутые ссылки формулы. owner_kind=profile — итоговая формула, scale — формула субшкалы. '
  'question_code совпадает с суффиксом Q<N> и с survey_template_questions.question_code.';

CREATE INDEX IF NOT EXISTS idx_formula_refs_owner
  ON surveys.formula_refs (owner_kind, owner_id);
CREATE INDEX IF NOT EXISTS idx_formula_refs_question
  ON surveys.formula_refs (template_question_id);

-- ---------- 09.1 Совместимость: question_code должен быть уникален в версии ----------
DO $do$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint
                 WHERE conrelid = 'surveys.survey_template_questions'::regclass
                   AND contype = 'u'
                   AND pg_get_constraintdef(oid) ILIKE '%(template_version_id, question_code)%') THEN
    RAISE WARNING 'Нет уникальности (template_version_id, question_code). '
                  'Проверьте часть 00 и описание целевой схемы: формулы на Q<N> не должны разрешаться неоднозначно.';
  END IF;
END $do$;

-- ---------- 09.2 Диагностика: формулы, ссылающиеся на отсутствующие коды ----------
CREATE OR REPLACE VIEW surveys.v_broken_formula_refs AS
SELECT f.owner_kind,
       f.owner_id,
       f.question_code,
       f.template_version_id
FROM surveys.formula_refs f
LEFT JOIN surveys.survey_template_questions q
  ON q.template_version_id = f.template_version_id
 AND q.question_code = f.question_code
WHERE q.id IS NULL;

COMMIT;
