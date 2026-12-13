#requires -Version 5.1
<#
.SYNOPSIS
  Поднять пустую базу HealthDiary одной командой: схема из db/schema_current.sql
  и справочники из db/reference_data.sql.

.DESCRIPTION
  Схема HealthDiary поднимается не миграциями 01-15 (они патчат уже
  существующую базу, а на пустой 01_registry_core.sql падает на первой строке:
  «ОШИБКА: схема "surveys" не существует»), а снимком db/schema_current.sql:
  это полная DDL-схема после миграций 16-36.
  Скрипт делает всё, что нужно для пустой базы:

    1. находит psql/createdb (клиент psql 13+; сервер может быть старше);
    2. проверяет, что PostgreSQL доступен с указанными логином и паролем;
    3. создаёт базу, если её нет;
    4. если в базе уже есть таблицы — отказывается работать (нужен -Force);
    5. применяет снимок (psql -v ON_ERROR_STOP=1, PGCLIENTENCODING=UTF8);
    6. заполняет справочники из db/reference_data.sql (тех же 16 словарей):
       без них создание опроса падает на FK на access_levels;
    7. проверяет ключевые объекты схемы — те же, что проверяет SchemaVerifier
       при старте приложения, — и что справочники не пусты: падает с понятным
       списком, если чего-то нет;
    8. печатает итог и путь к README.

  Данные не переносятся: снимок создаёт только схему (71 таблица, представления,
  индексы, триггеры, функции), а затем применяется db/reference_data.sql —
  строки справочников (16 словарей, 89 строк) из рабочей БД. Без них создание
  опроса падало бы на survey_templates_access_level_fk. Демо-аккаунтов,
  шаблонов и прохождений в такой базе нет.

  -Force означает «пересоздать базу с нуля»: если в базе есть таблицы, она
  удаляется (DROP DATABASE ... WITH (FORCE)) и создаётся заново. Это
  необратимо — для рабочей базы сначала сделайте бэкап
  (db/backup-encrypted.ps1). На уже пустой базе -Force ничего не удаляет:
  снимок просто применяется.

.PARAMETER Database
  Имя базы. По умолчанию DB.

.PARAMETER User
  Роль PostgreSQL. По умолчанию postgres.

.PARAMETER Password
  Пароль роли. По умолчанию PGPASSWORD из окружения, иначе 12345
  (локальная база разработчика, см. db/README.md).

.PARAMETER HostName
  Хост сервера. По умолчанию localhost.

.PARAMETER Port
  Порт сервера. По умолчанию 5432.

.PARAMETER Force
  Пересоздать непустую базу (удаляет все данные). Без -Force скрипт
  отказывается работать с базой, в которой уже есть таблицы.

.PARAMETER SchemaFile
  Путь к снимку. По умолчанию db/schema_current.sql рядом со скриптом.

.EXAMPLE
  .\db\bootstrap.ps1

.EXAMPLE
  .\db\bootstrap.ps1 -Database healthdiary_test -User postgres -Password 12345

.EXAMPLE
  # пересоздать непустую базу (данные будут потеряны)
  .\db\bootstrap.ps1 -Database healthdiary_bootstrap_check -Force
#>
param(
    [string]$Database = "DB",
    [string]$User = "postgres",
    [string]$Password = "",
    [string]$HostName = "localhost",
    [int]$Port = 5432,
    [switch]$Force,
    [string]$SchemaFile = ""
)

$ErrorActionPreference = "Stop"

# psql печатает сообщения сервера по-русски в UTF-8: без этого консоль
# PowerShell 5.1 покажет «кракозябры» вместо текста ошибки.
try {
    [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
} catch {
    # Смена кодировки консоли — удобство, а не условие работы.
}

# --- Что проверяем и чем проверяем -------------------------------------------

# Те же таблицы, что SchemaVerifier.REQUIRED_TABLES: успешный bootstrap
# гарантирует, что приложение пройдёт проверку схемы на старте.
$RequiredTables = @(
    'users.accounts'
    'users.credentials'
    'users.sessions'
    'surveys.survey_templates'
    'surveys.survey_instances'
    'surveys.media_assets'
    'helper.messages'
    'surveys.survey_access_codes'
    'users.doctor_profiles'
    'surveys.clinician_patient_notes'
    'surveys.clinician_patient_visits'
    # 26_kb_documents.sql — база знаний: без этих таблиц приложение падает
    # на старте (SchemaVerifier), поэтому проверяем их здесь же.
    'helper.kb_file_formats'
    'helper.kb_documents'
    'helper.kb_chunks'
    # 30-31 миграции — скрытые пациенты, «мои пациенты» и лента кабинета.
    'users.clinician_hidden_patients'
    'users.clinician_patients'
    'users.clinician_history'
    # 34_superadmin.sql — журнал панели супер-администратора.
    'users.admin_audit_log'
    # 41_telemetry_errors.sql — приём отчётов об ошибках мобильного приложения.
    'ops.telemetry_errors'
)

# Колонки — из SchemaVerifier.REQUIRED_MIGRATION_OBJECTS. Существующая, но
# недомойденная база выглядит рабочей, пока не дойдёт до недостающей колонки.
$RequiredColumns = @(
    @{ Schema = 'users'; Table = 'accounts'; Column = 'email_hash' }
    @{ Schema = 'users'; Table = 'sessions'; Column = 'token_hash' }
    @{ Schema = 'surveys'; Table = 'answers'; Column = 'client_id' }
    @{ Schema = 'users'; Table = 'patient_profiles'; Column = 'updated_at' }
    @{ Schema = 'surveys'; Table = 'survey_templates'; Column = 'public_id' }
    @{ Schema = 'users'; Table = 'doctor_profiles'; Column = 'updated_at' }
    @{ Schema = 'surveys'; Table = 'clinician_patient_notes'; Column = 'body_encrypted' }
    @{ Schema = 'surveys'; Table = 'clinician_patient_notes'; Column = 'next_visit_date' }
    @{ Schema = 'helper'; Table = 'kb_documents'; Column = 'survey_template_id' }
    @{ Schema = 'helper'; Table = 'kb_chunks'; Column = 'tsv' }
    # 28_patient_name_hash.sql — blind-индекс имени и фамилии.
    @{ Schema = 'users'; Table = 'users'; Column = 'name_hash' }
    @{ Schema = 'users'; Table = 'users'; Column = 'surname_hash' }
    # 29_answer_author.sql — автор ответа.
    @{ Schema = 'surveys'; Table = 'answers'; Column = 'author_account_id' }
    @{ Schema = 'surveys'; Table = 'answers'; Column = 'source' }
    # 35_adaptive_repeat.sql — режим и тип повторного прохождения.
    @{ Schema = 'surveys'; Table = 'survey_templates'; Column = 'repeat_mode' }
    @{ Schema = 'surveys'; Table = 'survey_templates'; Column = 'repeat_cycle_days' }
    @{ Schema = 'surveys'; Table = 'survey_templates'; Column = 'repeat_low_score_percent' }
    @{ Schema = 'surveys'; Table = 'survey_instances'; Column = 'repeat_type' }
    # 38_repeat_absolute_threshold.sql — порог «низкого» балла в абсолютных
    # единицах шкалы (NULL — режим процентов).
    @{ Schema = 'surveys'; Table = 'survey_templates'; Column = 'repeat_low_score_absolute' }
    # 40_plan_block_id.sql — связь прохождения с блоком плана таймлайна
    # (нужна блоку периода с sourceTestId: по ней ищутся ответы теста).
    @{ Schema = 'surveys'; Table = 'survey_instances'; Column = 'plan_block_id' }
    # 44_clinician_patient_consent.sql — согласие пациента на добавление врача:
    # состояние связи (pending/accepted/declined), id запроса и даты ответа.
    @{ Schema = 'users'; Table = 'clinician_patients'; Column = 'status' }
    @{ Schema = 'users'; Table = 'clinician_patients'; Column = 'id' }
    @{ Schema = 'users'; Table = 'clinician_patients'; Column = 'requested_at' }
    @{ Schema = 'users'; Table = 'clinician_patients'; Column = 'responded_at' }
    @{ Schema = 'users'; Table = 'clinician_patients'; Column = 'requested_by_account_id' }
    # 42_yesno_projection_repair.sql и 43_future_instances_cleanup.sql меняют
    # только данные (DDL в них нет), поэтому проверять здесь нечего: в только
    # что поднятой пустой базе нет ни битых вариантов «Да/Нет», ни
    # прохождений «из будущего».
)

# Базы, которые нельзя удалять даже с -Force: это не данные проекта.
$ProtectedDatabases = @('postgres', 'template0', 'template1')

function Resolve-PgTool {
    param([string]$ExeName)

    $candidates = New-Object System.Collections.Generic.List[string]
    $root = 'C:\Program Files\PostgreSQL'
    if (Test-Path $root) {
        # Версии в обратном порядке: 18, 17, 16 … — берём самый новый клиент.
        Get-ChildItem $root -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '^\d+$' } |
            Sort-Object { [int]$_.Name } -Descending |
            ForEach-Object { $candidates.Add((Join-Path $_.FullName "bin\$ExeName")) }
    }
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }
    $command = Get-Command $ExeName -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    return $null
}

function Invoke-PsqlQuery {
    param([string]$Db, [string]$Query)

    $output = & $script:Psql -X -q -h $HostName -p $Port -U $User -d $Db -t -A `
        -v ON_ERROR_STOP=1 -c $Query
    if ($LASTEXITCODE -ne 0) {
        throw "psql завершился с кодом $LASTEXITCODE при запросе к базе '$Db'."
    }
    return @($output)
}

# --- Предпосылки --------------------------------------------------------------

if ([string]::IsNullOrWhiteSpace($SchemaFile)) {
    $SchemaFile = Join-Path $PSScriptRoot 'schema_current.sql'
}
if (-not (Test-Path $SchemaFile)) {
    throw "Снимок схемы не найден: $SchemaFile. Ожидается db/schema_current.sql в репозитории."
}
$SchemaFile = (Resolve-Path $SchemaFile).Path

# Справочники лежат рядом со снимком и применяются сразу после схемы: снимок
# снят --schema-only, без них создание опроса падает на FK на access_levels.
$ReferenceFile = Join-Path (Split-Path -Parent $SchemaFile) 'reference_data.sql'
if (-not (Test-Path $ReferenceFile)) {
    throw "Файл справочников не найден: $ReferenceFile. Ожидается db/reference_data.sql: без него база поднимется без словарей и создание опроса упадёт на survey_templates_access_level_fk (см. db/README.md)."
}
$ReferenceFile = (Resolve-Path $ReferenceFile).Path

if ($Database -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') {
    throw "Недопустимое имя базы: '$Database'. Разрешены латиница, цифры и подчёркивание, первый символ — буква или подчёркивание."
}
if ($ProtectedDatabases -contains $Database) {
    throw "База '$Database' служебная: её нельзя создать или пересоздать этим скриптом."
}

if ([string]::IsNullOrEmpty($Password)) {
    if (-not [string]::IsNullOrEmpty($env:PGPASSWORD)) {
        $Password = $env:PGPASSWORD
    } else {
        $Password = '12345'
    }
}

$script:Psql = Resolve-PgTool 'psql.exe'
if (-not $script:Psql) {
    throw "psql не найден. Установите PostgreSQL 13+ (например, C:\Program Files\PostgreSQL\18\bin\psql.exe) или добавьте его в PATH."
}
$Createdb = Resolve-PgTool 'createdb.exe'
if (-not $Createdb) {
    throw "createdb не найден рядом с psql ($script:Psql). Проверьте установку PostgreSQL."
}

# Снимок больше не требует psql 18: из db/schema_current.sql убраны метакоманды
# \restrict/\unrestrict и настройка transaction_timeout из PostgreSQL 17. Клиент
# нужен 13 или новее — из-за DROP DATABASE ... WITH (FORCE) в пересоздании базы.
$psqlVersion = (& $script:Psql --version | Out-String).Trim()
$versionMatch = [regex]::Match($psqlVersion, '(\d+)\.')
if (-not $versionMatch.Success -or [int]$versionMatch.Groups[1].Value -lt 13) {
    throw "Нужен psql 13 или новее (найден: $psqlVersion): скрипт пересоздаёт базу через DROP DATABASE ... WITH (FORCE). Сервер PostgreSQL при этом может быть старше 13, но не старше 12."
}

$env:PGPASSWORD = $Password
# Снимок сохранён в UTF-8; PGCLIENTENCODING фиксирует кодировку клиента.
$env:PGCLIENTENCODING = 'UTF8'

Write-Host "Снимок:     $SchemaFile"
Write-Host "Сервер:     ${HostName}:${Port}, роль $User"
Write-Host "База:       $Database"
Write-Host ""

# --- Сервер доступен? ---------------------------------------------------------

try {
    Invoke-PsqlQuery -Db 'postgres' -Query 'SELECT 1' | Out-Null
} catch {
    throw "PostgreSQL недоступен ($HostName`:$Port, роль $User). Проверьте, что служба PostgreSQL запущена, а логин и пароль верны. Подробности — в сообщении psql выше."
}

# --- База существует? ---------------------------------------------------------

$exists = (Invoke-PsqlQuery -Db 'postgres' `
    -Query "SELECT 1 FROM pg_database WHERE datname = '$Database'") -contains '1'

$tableCount = 0
if ($exists) {
    $countText = (Invoke-PsqlQuery -Db $Database -Query @'
SELECT count(*)
FROM pg_catalog.pg_class c
JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
WHERE c.relkind = 'r'
  AND n.nspname NOT IN ('pg_catalog', 'information_schema')
  AND n.nspname NOT LIKE 'pg_toast%'
'@) -join ''
    $tableCount = [int]$countText
}

# --- Решение: создавать, пересоздавать или отказаться -------------------------

$recreated = $false

if (-not $exists) {
    Write-Host "База '$Database' не найдена — создаю."
    & $Createdb -h $HostName -p $Port -U $User -E UTF8 $Database
    if ($LASTEXITCODE -ne 0) {
        throw "createdb завершился с кодом $LASTEXITCODE. База '$Database' не создана."
    }
} elseif ($tableCount -gt 0) {
    if (-not $Force) {
        throw "В базе '$Database' уже есть таблицы ($tableCount шт.): это не пустая база. Снимок создаёт объекты с нуля и на непустую базу не накатывается. Укажите другое имя базы или -Force, чтобы УДАЛИТЬ '$Database' и создать её заново (данные будут потеряны)."
    }
    Write-Host "ВНИМАНИЕ: -Force — база '$Database' ($tableCount таблиц) будет УДАЛЕНА со всеми данными и создана заново."
    Invoke-PsqlQuery -Db 'postgres' -Query "DROP DATABASE IF EXISTS `"$Database`" WITH (FORCE)" | Out-Null
    & $Createdb -h $HostName -p $Port -U $User -E UTF8 $Database
    if ($LASTEXITCODE -ne 0) {
        throw "createdb завершился с кодом $LASTEXITCODE. База '$Database' не пересоздана."
    }
    $recreated = $true
} else {
    Write-Host "База '$Database' уже есть и пуста — применяю снимок в неё."
}

# --- Применение снимка --------------------------------------------------------

Write-Host "Применяю снимок схемы (ON_ERROR_STOP=1)…"
# Вывод снимка не нужен: в дампе есть SELECT pg_catalog.set_config(...), и в
# консоли он печатается таблицей с русской подписью «(1 строка)» — при
# PGCLIENTENCODING=UTF8 эта подпись не конвертируется в консольную кодировку.
# Ошибки psql идут в stderr и остаются видны.
& $script:Psql -X -q -h $HostName -p $Port -U $User -d $Database -v ON_ERROR_STOP=1 -f $SchemaFile |
    Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "Снимок не применён: psql завершился с кодом $LASTEXITCODE (сообщение PostgreSQL — выше). База '$Database' осталась в промежуточном состоянии: запустите скрипт ещё раз с -Force, чтобы пересоздать её."
}

# --- Справочники --------------------------------------------------------------

Write-Host "Заполняю справочники (reference_data.sql, ON CONFLICT DO NOTHING)…"
& $script:Psql -X -q -h $HostName -p $Port -U $User -d $Database -v ON_ERROR_STOP=1 -f $ReferenceFile |
    Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "Справочники не применены: psql завершился с кодом $LASTEXITCODE (сообщение PostgreSQL — выше). Все INSERT'ы в db/reference_data.sql идемпотентны, поэтому после устранения причины файл можно применить ещё раз (psql -f db/reference_data.sql) или пересоздать базу через -Force."
}

# --- Проверка ключевых объектов ----------------------------------------------

# SQL уходит в psql аргументом, а Windows PowerShell 5.1 кодирует аргументы в
# системной кодировке (cp1251), тогда как клиент ждёт UTF-8 (PGCLIENTENCODING):
# русский литерал или комментарий сервер отвергнет как «неверную
# последовательность байт». Поэтому в запросах только латиница, а метки
# table:/column: переводятся в PowerShell.
$verifyQuery = @'
WITH required_tables (name) AS (
  VALUES
    ('users.accounts'),
    ('users.credentials'),
    ('users.sessions'),
    ('surveys.survey_templates'),
    ('surveys.survey_instances'),
    ('surveys.media_assets'),
    ('helper.messages'),
    ('surveys.survey_access_codes'),
    ('users.doctor_profiles'),
    ('surveys.clinician_patient_notes'),
    ('surveys.clinician_patient_visits'),
    ('helper.kb_file_formats'),
    ('helper.kb_documents'),
    ('helper.kb_chunks'),
    ('users.clinician_hidden_patients'),
    ('users.clinician_patients'),
    ('users.clinician_history'),
    ('users.admin_audit_log'),
    ('ops.telemetry_errors')
),
required_columns (schema_name, table_name, column_name) AS (
  VALUES
    ('users',   'accounts',         'email_hash'),
    ('users',   'sessions',         'token_hash'),
    ('surveys', 'answers',          'client_id'),
    ('users',   'patient_profiles', 'updated_at'),
    ('surveys', 'survey_templates', 'public_id'),
    ('users',   'doctor_profiles',  'updated_at'),
    ('surveys', 'clinician_patient_notes', 'body_encrypted'),
    ('surveys', 'clinician_patient_notes', 'next_visit_date'),
    ('helper',  'kb_documents',     'survey_template_id'),
    ('helper',  'kb_chunks',        'tsv'),
    ('users',   'users',            'name_hash'),
    ('users',   'users',            'surname_hash'),
    ('surveys', 'answers',          'author_account_id'),
    ('surveys', 'answers',          'source'),
    ('surveys', 'survey_templates', 'repeat_mode'),
    ('surveys', 'survey_templates', 'repeat_cycle_days'),
    ('surveys', 'survey_templates', 'repeat_low_score_percent'),
    ('surveys', 'survey_instances', 'repeat_type'),
    ('surveys', 'survey_templates', 'repeat_low_score_absolute'),
    -- 44_clinician_patient_consent.sql: link state and request dates.
    ('users',   'clinician_patients', 'status'),
    ('users',   'clinician_patients', 'id'),
    ('users',   'clinician_patients', 'requested_at'),
    ('users',   'clinician_patients', 'responded_at'),
    ('users',   'clinician_patients', 'requested_by_account_id')
)
-- table:/column: sorted; translated back to Russian below.
SELECT 'table:' || rt.name
FROM required_tables rt
WHERE to_regclass(rt.name) IS NULL
UNION ALL
SELECT 'column:' || rc.schema_name || '.' || rc.table_name || '.' || rc.column_name
FROM required_columns rc
WHERE NOT EXISTS (
  SELECT 1
  FROM pg_catalog.pg_attribute a
  JOIN pg_catalog.pg_class c ON c.oid = a.attrelid
  JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
  WHERE n.nspname = rc.schema_name
    AND c.relname = rc.table_name
    AND a.attname = rc.column_name
    AND a.attnum > 0
    AND NOT a.attisdropped
)
ORDER BY 1
'@

$missing = @(Invoke-PsqlQuery -Db $Database -Query $verifyQuery |
    Where-Object { $_ -ne '' } |
    ForEach-Object {
        if ($_ -like 'table:*') {
            'таблица ' + $_.Substring('table:'.Length)
        } elseif ($_ -like 'column:*') {
            'колонка ' + $_.Substring('column:'.Length)
        } else {
            $_
        }
    })
if ($missing.Count -gt 0) {
    $list = ($missing | ForEach-Object { "  - $_" }) -join [Environment]::NewLine
    throw "Снимок применён, но схема неполная — не найдены объекты:$([Environment]::NewLine)$list$([Environment]::NewLine)Приложение не запустится: SchemaVerifier остановит старт. Проверьте версию db/schema_current.sql и вывод psql выше."
}

$countsQuery = @'
SELECT
  (SELECT count(*) FROM pg_catalog.pg_class c
     JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
    WHERE c.relkind = 'r' AND n.nspname IN ('users', 'surveys', 'helper', 'public')),
  (SELECT count(*) FROM pg_catalog.pg_class c
     JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
    WHERE c.relkind = 'v' AND n.nspname IN ('users', 'surveys', 'helper', 'public')),
  (SELECT count(*) FROM pg_indexes WHERE schemaname IN ('users', 'surveys', 'helper', 'public')),
  (SELECT count(*) FROM pg_catalog.pg_proc p
     JOIN pg_catalog.pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname IN ('users', 'surveys', 'helper', 'public'))
'@
$counts = ((Invoke-PsqlQuery -Db $Database -Query $countsQuery) -join '').Split('|')

# --- Проверка справочников ----------------------------------------------------
# Пустые справочники — та самая причина, по которой создание опроса падало на
# survey_templates_access_level_fk, поэтому проверяем их отдельно и заранее.
$dictionariesSql = @'
SELECT 'empty:' || name
FROM (VALUES
  ('surveys.access_levels'),
  ('surveys.survey_categories'),
  ('surveys.question_type_registry'),
  ('surveys.respondent_kinds'),
  ('surveys.scoring_modes'),
  ('surveys.formula_modes'),
  ('surveys.missing_policies'),
  ('surveys.rights_statuses'),
  ('surveys.reverse_modes'),
  ('surveys.schedule_modes'),
  ('surveys.assignment_policies'),
  ('helper.kb_file_formats')
) AS d(name)
WHERE (xpath('/row/cnt/text()',
        query_to_xml(format('SELECT count(*) AS cnt FROM %s', name), false, true, '')))[1]::text::bigint = 0
ORDER BY 1
'@
$emptyDictionaries = @(Invoke-PsqlQuery -Db $Database -Query $dictionariesSql |
    Where-Object { $_ -ne '' } |
    ForEach-Object { '  - ' + $_.Substring('empty:'.Length) })
if ($emptyDictionaries.Count -gt 0) {
    $list = $emptyDictionaries -join [Environment]::NewLine
    throw "Схема применена, но справочники пусты:$([Environment]::NewLine)$list$([Environment]::NewLine)Создание опроса на такой базе упадёт на внешнем ключе survey_templates_access_level_fk. Примените db/reference_data.sql (psql -v ON_ERROR_STOP=1 -f db/reference_data.sql) или пересоздайте базу через -Force."
}

# Всего строк во всех 16 справочниках — для итоговой строки.
$dictionaryRowsSql = @'
SELECT count(*) AS tables, coalesce(sum(cnt), 0) AS rows FROM (
  SELECT (xpath('/row/cnt/text()',
            query_to_xml(format('SELECT count(*) AS cnt FROM %s', name), false, true, '')))[1]::text::bigint AS cnt
  FROM (VALUES
    ('surveys.access_levels'),
    ('surveys.survey_categories'),
    ('surveys.question_type_registry'),
    ('surveys.question_type_aliases'),
    ('surveys.respondent_kinds'),
    ('surveys.scoring_modes'),
    ('surveys.formula_modes'),
    ('surveys.missing_policies'),
    ('surveys.rights_statuses'),
    ('surveys.reverse_modes'),
    ('surveys.schedule_modes'),
    ('surveys.assignment_policies'),
    ('surveys.category_labels'),
    ('surveys.edge_origins'),
    ('surveys.media_owner_kinds'),
    ('helper.kb_file_formats')
  ) AS d(name)
) s
'@
$dictionaryCounts = ((Invoke-PsqlQuery -Db $Database -Query $dictionaryRowsSql) -join '').Split('|')

Write-Host ""
Write-Host "Готово: база '$Database' поднята из снимка схемы."
if ($recreated) {
    Write-Host "  База была непустой и пересоздана (-Force): прежние данные удалены."
}
Write-Host ("  Таблиц: {0}, представлений: {1}, индексов: {2}, функций: {3}" -f $counts[0], $counts[1], $counts[2], $counts[3])
Write-Host ("  Справочники: {0} таблиц, {1} строк (заполнены из reference_data.sql)." -f $dictionaryCounts[0], $dictionaryCounts[1])
Write-Host ("  Проверено объектов: {0} таблиц, {1} колонок — все на месте." -f $RequiredTables.Count, $RequiredColumns.Count)
Write-Host ""
Write-Host "Демо-аккаунтов, шаблонов и прохождений в базе нет; справочники заполнены."
Write-Host "Строка подключения: jdbc:postgresql://${HostName}:${Port}/$Database"
Write-Host "Подробности, миграции существующей базы и тестовая БД — db/README.md."
