-- ============================================================
-- HealthDiary · часть 03 из 14 — мост типов и категорий
-- Конструктор присылает single / multiple / yesno / likert, а БД хранит
-- choice / multiple_choice / yes_no. Переименовывать существующие коды
-- опасно, поэтому соответствие живёт отдельной таблицей.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 03.1 Недостающий тип ----------
INSERT INTO surveys.question_type_registry
  (code, display_name, config_schema, answer_schema, lifecycle_status, created_at)
VALUES ('likert', 'Шкала Лайкерта', '{}'::jsonb, '{}'::jsonb, 'active', now())
ON CONFLICT (code) DO NOTHING;

-- ---------- 03.2 Соответствие кодов ----------
CREATE TABLE IF NOT EXISTS surveys.question_type_aliases (
  constructor_code TEXT PRIMARY KEY,
  registry_code    TEXT NOT NULL
      REFERENCES surveys.question_type_registry(code) ON UPDATE CASCADE,
  note             TEXT,
  created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.question_type_aliases IS
  'Импортёр переводит question.type по этой таблице. Новый тип = INSERT строки, DDL не нужен.';

INSERT INTO surveys.question_type_aliases (constructor_code, registry_code, note) VALUES
  ('single',          'choice',          'один вариант'),
  ('multiple',        'multiple_choice', 'несколько вариантов'),
  ('yesno',           'yes_no',          'да/нет'),
  ('scale',           'scale',           'числовая шкала'),
  ('text',            'text',            'свободный текст'),
  ('number',          'number',          'число'),
  ('likert',          'likert',          'добавлено миграцией'),
  ('choice',          'choice',          'код БД'),
  ('multiple_choice', 'multiple_choice', 'код БД'),
  ('yes_no',          'yes_no',          'код БД'),
  ('date',            'date',            'код БД'),
  ('matrix',          'matrix',          'код БД'),
  ('ranking',         'ranking',         'код БД')
ON CONFLICT (constructor_code) DO NOTHING;

-- ---------- 03.3 Подписи категорий ----------
CREATE TABLE IF NOT EXISTS surveys.category_labels (
  label         TEXT PRIMARY KEY,
  category_code TEXT NOT NULL
      REFERENCES surveys.survey_categories(code) ON UPDATE CASCADE,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.category_labels IS
  'Конструктор присылает подписи (Неврология), а не коды. Подпись, которой нет здесь, '
  'сохраняется в survey_templates.category_label, а не подменяется другим кодом.';

INSERT INTO surveys.category_labels (label, category_code) VALUES
  ('Неврология',  'neuro'),
  ('Кардиология', 'cardio'),
  ('Психология',  'psycho')
ON CONFLICT (label) DO NOTHING;

-- ---------- 03.4 Проверка покрытия ----------
CREATE OR REPLACE VIEW surveys.v_unknown_question_types AS
SELECT DISTINCT q.question_type_code
FROM surveys.survey_template_questions q
LEFT JOIN surveys.question_type_aliases a ON a.constructor_code = q.question_type_code
WHERE a.constructor_code IS NULL
  AND NOT EXISTS (SELECT 1 FROM surveys.question_type_registry r
                  WHERE r.code = q.question_type_code);

COMMIT;
