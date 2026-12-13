-- ============================================================
-- HealthDiary · часть 02 из 14 — справочники подсчёта
-- Политика пропусков, права на методику, режимы формулы и reverse.
-- Каждый справочник хранит ui_code — значение, которое присылает конструктор.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 02.1 Политика пропусков ----------
CREATE TABLE IF NOT EXISTS surveys.missing_policies (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  ui_code      TEXT UNIQUE,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.missing_policies IS
  'Политика пропусков. ui_code — как значение приходит в JSON: requireAll, ignore, zero.';

INSERT INTO surveys.missing_policies (code, display_name, ui_code) VALUES
  ('require_all', 'Требовать все ответы',  'requireAll'),
  ('ignore',      'Игнорировать пропуски', 'ignore'),
  ('zero',        'Считать пропуск нулём', 'zero')
ON CONFLICT (code) DO NOTHING;

-- ---------- 02.2 Права на методику ----------
CREATE TABLE IF NOT EXISTS surveys.rights_statuses (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  ui_code      TEXT UNIQUE,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.rights_statuses IS
  'Статус прав на методику. Коды конструктора: unchecked, permitted, permission-needed, public-domain.';

INSERT INTO surveys.rights_statuses (code, display_name, ui_code) VALUES
  ('not_checked',   'Права не проверены',     'unchecked'),
  ('permitted',     'Разрешение подтверждено','permitted'),
  ('restricted',    'Требуется разрешение',   'permission-needed'),
  ('public_domain', 'Общественное достояние', 'public-domain'),
  ('unknown',       'Статус неизвестен',      NULL)
ON CONFLICT (code) DO NOTHING;

-- ---------- 02.3 Режимы формулы / агрегации ----------
CREATE TABLE IF NOT EXISTS surveys.formula_modes (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  ui_code      TEXT UNIQUE,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.formula_modes IS
  'Один справочник для formulaMode профиля и aggregation_method шкал. ui_code — значение из UI, включая weightedMean.';

INSERT INTO surveys.formula_modes (code, display_name, ui_code) VALUES
  ('sum',           'Простое суммирование',    'sum'),
  ('weighted',      'Взвешенное суммирование', 'weighted'),
  ('mean',          'Среднее значение',        'mean'),
  ('weighted_mean', 'Взвешенное среднее',      'weightedMean'),
  ('custom',        'Своя формула',            'custom'),
  ('weighted_sum',  'Взвешенная сумма (БД)',   NULL),
  ('min',           'Минимум',                 NULL),
  ('max',           'Максимум',                NULL),
  ('formula',       'Формула (БД)',            NULL)
ON CONFLICT (code) DO NOTHING;

-- ---------- 02.4 Способы обратного кодирования ----------
CREATE TABLE IF NOT EXISTS surveys.reverse_modes (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.reverse_modes IS
  'none, boolean, range, lookup, formula — из старой модели; per_option — обратный балл отдельного варианта.';

INSERT INTO surveys.reverse_modes (code, display_name) VALUES
  ('none',       'Без обратного кодирования'),
  ('boolean',    'Булево (инверсия)'),
  ('range',      'По диапазону шкалы'),
  ('lookup',     'По таблице соответствий'),
  ('formula',    'По формуле'),
  ('per_option', 'Обратный балл варианта')
ON CONFLICT (code) DO NOTHING;

-- ---------- 02.5 Режимы оценивания вопроса ----------
CREATE TABLE IF NOT EXISTS surveys.scoring_modes (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  is_active    BOOLEAN NOT NULL DEFAULT TRUE,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE surveys.scoring_modes IS
  'Как считается балл вопроса: число из ответа, балл варианта, веса вариантов, формула.';

INSERT INTO surveys.scoring_modes (code, display_name) VALUES
  ('direct_numeric',     'Число из ответа напрямую'),
  ('option_map',         'Балл по варианту ответа'),
  ('per_option_weights', 'Веса вариантов + коэффициент'),
  ('formula',            'Формула')
ON CONFLICT (code) DO NOTHING;

COMMIT;
