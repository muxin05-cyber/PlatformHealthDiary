-- ============================================================
-- HealthDiary · часть 11 из 14 — медиа
-- Конструктор хранит картинку вопроса как Base64 data URI в q.image.
-- В БД — только метаданные и ключ хранилища: без Base64.
-- ============================================================
BEGIN;
SELECT surveys.assert_base_schema();

-- ---------- 11.1 Типы владельцев файла ----------
CREATE TABLE IF NOT EXISTS surveys.media_owner_kinds (
  code         TEXT PRIMARY KEY,
  display_name TEXT NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO surveys.media_owner_kinds (code, display_name) VALUES
  ('template',           'Опрос'),
  ('question',           'Вопрос версии'),
  ('methodology_version','Версия методики'),
  ('answer',             'Ответ пациента')
ON CONFLICT (code) DO NOTHING;

-- ---------- 11.2 Файлы ----------
CREATE TABLE IF NOT EXISTS surveys.media_assets (
  id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  owner_kind  TEXT NOT NULL REFERENCES surveys.media_owner_kinds(code) ON UPDATE CASCADE,
  owner_id    UUID NOT NULL,
  mime_type   TEXT NOT NULL,
  byte_size   BIGINT NOT NULL CHECK (byte_size > 0),
  sha256      TEXT NOT NULL,
  storage_key TEXT NOT NULL,
  alt_text    TEXT,
  width_px    INTEGER,
  height_px   INTEGER,
  uploaded_by UUID REFERENCES users.accounts(id) ON DELETE SET NULL,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (sha256)
);
COMMENT ON TABLE surveys.media_assets IS
  'Файлы опросов. Один и тот же файл не дублируется (UNIQUE sha256). '
  'Содержимое лежит в объектном хранилище по storage_key, в БД только метаданные.';
COMMENT ON COLUMN surveys.media_assets.storage_key IS
  'Путь/ключ в файловом хранилище или URL CDN. Base64 в БД не хранить.';
COMMENT ON COLUMN surveys.media_assets.owner_kind IS
  'question — картинка вопроса; при импорте q.image выгружается сюда, в JSON остаётся ссылка.';

CREATE INDEX IF NOT EXISTS idx_media_owner
  ON surveys.media_assets (owner_kind, owner_id);
CREATE INDEX IF NOT EXISTS idx_media_created
  ON surveys.media_assets (created_at DESC);

-- ---------- 11.3 У вопроса — ссылка на файл ----------
ALTER TABLE surveys.survey_template_questions
  ADD COLUMN IF NOT EXISTS image_media_id UUID
      REFERENCES surveys.media_assets(id) ON DELETE SET NULL;

COMMENT ON COLUMN surveys.survey_template_questions.image_media_id IS
  'Картинка вопроса. Пусто, если q.image отсутствует.';

COMMIT;
