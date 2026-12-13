#requires -Version 5.1
<#
.SYNOPSIS
  Идемпотентный сид демо-аккаунтов HealthDiary: 1 врач + 4 пациента.

.DESCRIPTION
  Создаёт через API (POST /api/auth/register) пять локальных демо-учёток
  и довыдаёт роли через psql (INSERT INTO users.account_roles ... ON CONFLICT
  DO NOTHING). Повторный запуск ничего не дублирует: если почта уже занята,
  аккаунт не создаётся заново, а только довыдаются недостающие роли.

  КОДИРОВКА (важно для Windows PowerShell 5.1):
    - сам файл сохранён в UTF-8 С BOM, поэтому кириллические литералы
      («Иван Петров», …) парсятся корректно;
    - тело запроса отправляется ТОЛЬКО байтами UTF-8
      ([System.Text.Encoding]::UTF8.GetBytes), ответ читается тоже как UTF-8 —
      имя доезжает до сервера и обратно без порчи;
    - после входа скрипт сверяет, что сервер вернул ровно то же имя, и
      предупреждает, если оно испортилось (см. tools/create-test-account.ps1
      и docs/testing-guide.md, раздел «Создать тестовый аккаунт с кириллицей»).

  ACCOUNT_ID:
    POST /api/auth/register и POST /api/auth/login возвращают accountId прямо
    в теле ответа (AuthResponseDto: accountId/email/displayName/token), поэтому
    HMAC-вычисление email_hash для поиска id не нужно. Логин даёт «истинный»
    accountId из БД и заодно проверяет пароль и имя.

  РОЛИ:
    Регистрация всегда выдаёт role_code = 'patient'. Валидные коды заданы
    CHECK-ограничением users.account_roles_role_code_check:
      patient, clinician, survey_architect, analytics_viewer, admin.
    Кабинет врача открывают ТОЛЬКО clinician / survey_architect / admin
    (backend ClinicianAccess). analytics_viewer — допустимый код в БД, но
    backend его при проверке кабинета НЕ учитывает; он выдаётся врачу-аналитику
    для полноты записи, а доступ к кабинету обеспечивает clinician.

  ОПРОСЫ:
    Создание опроса через API конструктора требует полное definition-payload
    (секции, вопросы, варианты), которое хрупко собирать скриптом. Поэтому сид
    опросы НЕ создаёт: в конце печатается «опросы создаются вручную в
    конструкторе».

.PARAMETER Database
  Имя базы, куда выдаются роли. По умолчанию DB.

.PARAMETER Host / HostName
  Хост PostgreSQL. По умолчанию 127.0.0.1. Параметр называется -HostName, как
  в db/bootstrap.ps1, потому что $Host — зарезервированная переменная
  PowerShell; -Host подключён как псевдоним, так что работает и он.

.PARAMETER Port
  Порт PostgreSQL. По умолчанию 5432.

.PARAMETER DbUser
  Роль PostgreSQL. По умолчанию postgres. Пароль берётся из PGPASSWORD,
  иначе 12345 (локальная база разработчика, см. db/README.md).

.PARAMETER ApiBase
  Базовый адрес запущенного backend. По умолчанию http://127.0.0.1:8080.
  Скрипт требует уже поднятый backend по этому адресу.

.PARAMETER Confirm
  Перед изменениями спросить подтверждение (Y/N). Без -Confirm скрипт
  выполняется сразу — удобно для автоматизации и повторных прогонов.

.EXAMPLE
  # тестовая база против стенда на 8097
  .\db\seed-demo.ps1 -Database healthdiary_test -ApiBase http://127.0.0.1:8097

.EXAMPLE
  # с подтверждением
  .\db\seed-demo.ps1 -Confirm

.EXAMPLE
  # повторный прогон: не должен дублировать аккаунты и роли
  .\db\seed-demo.ps1 -Database healthdiary_test -ApiBase http://127.0.0.1:8097
#>

[CmdletBinding()]
param(
    [string]$Database = 'DB',

    [Alias('Host')]
    [string]$HostName = '127.0.0.1',

    [int]$Port = 5432,

    [string]$DbUser = 'postgres',

    [string]$ApiBase = 'http://127.0.0.1:8080',

    [switch]$Confirm
)

$ErrorActionPreference = 'Stop'

# psql печатает сообщения сервера по-русски в UTF-8: без этого консоль
# PowerShell 5.1 покажет «кракозябры». Смена кодировки — удобство, не условие.
try {
    [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
} catch {
}

# --- Демо-учётки (источник: demo-users.txt) ----------------------------------
# Roles — роли СВЕРХ patient (patient всегда выдаётся регистрацией).
$demoUsers = @(
    [ordered]@{
        Label       = 'Врач'
        Email       = 'ivan.petrov@healthdiary.local'
        Password    = 'IvanPetrov2026!'
        DisplayName = 'Иван Петров'
        Roles       = @('clinician', 'survey_architect', 'analytics_viewer')
    },
    [ordered]@{
        Label       = 'Пациент 1'
        Email       = 'mihail.muhin@healthdiary.local'
        Password    = 'MuhinMihail2026!'
        DisplayName = 'Мухин Михаил'
        Roles       = @()
    },
    [ordered]@{
        Label       = 'Пациент 2'
        Email       = 'test1@healthdiary.local'
        Password    = 'Test1Pass2026!'
        DisplayName = 'Тест1'
        Roles       = @()
    },
    [ordered]@{
        Label       = 'Пациент 3'
        Email       = 'test2@healthdiary.local'
        Password    = 'Test2Pass2026!'
        DisplayName = 'Тест2'
        Roles       = @()
    },
    [ordered]@{
        Label       = 'Пациент 4'
        Email       = 'test3@healthdiary.local'
        Password    = 'Test3Pass2026!'
        DisplayName = 'Тест3'
        Roles       = @()
    }
)

# --- Поиск psql --------------------------------------------------------------
function Resolve-Psql {
    # Возвращает РОВНО один путь (string), иначе $null. Результат сканирования
    # собран в переменную, а не пропущен через конвейер с `return` внутри
    # ForEach-Object: в PowerShell 5.1 такой `return` выходит только из блока
    # ForEach-Object, и функция успевала выдать путь второй раз из Get-Command —
    # `$script:Psql` становился массивом из двух строк, и `& $script:Psql`
    # молча не запускал psql (пустой $LASTEXITCODE).
    $candidates = @()
    $root = 'C:\Program Files\PostgreSQL'
    if (Test-Path $root) {
        $candidates = Get-ChildItem $root -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '^\d+$' } |
            Sort-Object { [int]$_.Name } -Descending |
            ForEach-Object { Join-Path $_.FullName 'bin\psql.exe' }
    }
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) { return $candidate }
    }
    $command = Get-Command 'psql.exe' -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    return $null
}

$script:Psql = Resolve-Psql
if (-not $script:Psql) {
    throw "psql не найден. Установите PostgreSQL (например, C:\Program Files\PostgreSQL\18\bin\psql.exe) или добавьте его в PATH."
}

# Пароль БД: PGPASSWORD из окружения, иначе 12345 (как в db/bootstrap.ps1).
if ([string]::IsNullOrEmpty($env:PGPASSWORD)) {
    $env:PGPASSWORD = '12345'
}
# Наши SQL-запросы состоят только из латиницы (UUID, role_code), но фиксируем
# кодировку клиента на случай сообщений сервера.
$env:PGCLIENTENCODING = 'UTF8'

# --- HTTP-хелперы (тело — байтами UTF-8, ответ читаем как UTF-8) --------------
function Read-Utf8Stream {
    param($Response)
    $stream = $Response.RawContentStream
    if ($null -ne $stream) {
        $stream.Position = 0
        $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
        try {
            return $reader.ReadToEnd()
        } finally {
            $reader.Dispose()
        }
    }
    # PowerShell 7 / старый ответ без RawContentStream: Content уже строка,
    # но только если сервер объявил charset=UTF-8 (в текущей сборке — да).
    return [string]$Response.Content
}

function Read-ErrorStream {
    param($HttpResponse)
    try {
        $stream = $HttpResponse.GetResponseStream()
        if ($null -ne $stream) {
            $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
            try {
                return $reader.ReadToEnd()
            } finally {
                $reader.Dispose()
            }
        }
    } catch {
    }
    return ''
}

function Invoke-ApiPost {
    param([string]$Uri, [string]$Json, [string]$Token = '')

    $headers = @{}
    if ($Token) { $headers['Authorization'] = "Bearer $Token" }

    $bytes = [System.Text.Encoding]::UTF8.GetBytes($Json)
    $result = [pscustomobject]@{
        Status    = 0
        Success   = $false
        Json      = $null
        ErrorText = ''
    }

    try {
        $response = Invoke-WebRequest -UseBasicParsing -Method Post -Uri $Uri `
            -ContentType 'application/json;charset=UTF-8' -Headers $headers -Body $bytes
        $result.Status = [int]$response.StatusCode
        $result.Success = $true
        $result.Json = (Read-Utf8Stream $response | ConvertFrom-Json)
    } catch {
        $httpResponse = $_.Exception.Response
        if ($null -ne $httpResponse) {
            $result.Status = [int]$httpResponse.StatusCode
            $result.ErrorText = Read-ErrorStream $httpResponse
        } else {
            # Нет HTTP-ответа — backend не поднят или адрес неверный.
            $result.Status = -1
            $result.ErrorText = $_.Exception.Message
        }
    }
    return $result
}

function Invoke-PsqlInsert {
    param([string]$Sql)
    # Аргументы списком (а не одной строкой) — надёжнее для Windows
    # PowerShell 5.1: не зависит от того, как PS цитирует аргумент с
    # пробелами и скобками. Присваивание в переменную (как db/bootstrap.ps1)
    # фиксирует $LASTEXITCODE, конвейер `| Out-Null` в 5.1 изредка даёт
    # «Cannot run a document in the middle of a pipeline».
    $psqlArgs = @('-X', '-q', '-h', $HostName, '-p', "$Port", '-U', $DbUser, '-d', $Database, '-v', 'ON_ERROR_STOP=1', '-c', $Sql)
    $null = & $script:Psql @psqlArgs
    $code = $LASTEXITCODE
    if ($code -ne 0) {
        throw "psql завершился с кодом $code (SQL: $Sql). Роли не выданы."
    }
}

# --- Заголовок и подтверждение ----------------------------------------------
Write-Host 'HealthDiary · сид демо-аккаунтов'
Write-Host ("  База:     $Database (psql {0}:{1}, роль {2})" -f $HostName, $Port, $DbUser)
Write-Host "  API:      $ApiBase"
Write-Host "  psql:     $script:Psql"
Write-Host ""

if ($Confirm) {
    Write-Host ("Будут созданы/обновлены {0} демо-аккаунта в базе '$Database' через API $ApiBase." -f $demoUsers.Count)
    $answer = Read-Host 'Продолжить? (Y/N)'
    if ($answer -notmatch '^[YyДд]') {
        Write-Host 'Отменено.'
        exit 0
    }
    Write-Host ""
}

# --- Обработка аккаунтов -----------------------------------------------------
$results = New-Object System.Collections.Generic.List[object]

foreach ($user in $demoUsers) {
    $label       = $user.Label
    $email       = $user.Email
    $password    = $user.Password
    $displayName = $user.DisplayName
    $roles       = @('patient') + $user.Roles

    Write-Host "[$label] $email"

    # 1) Регистрация. Если почта уже занята — сервер отвечает 409, и мы
    #    переходим к логину, чтобы получить существующий accountId.
    $registerBody = @{
        id          = [Guid]::NewGuid().ToString()
        email       = $email
        password    = $password
        displayName = $displayName
    } | ConvertTo-Json -Compress

    $reg = Invoke-ApiPost "$ApiBase/api/auth/register" $registerBody

    $created   = $false
    $accountId = $null

    if ($reg.Status -eq 201) {
        $created = $true
        $accountId = $reg.Json.accountId
    } elseif ($reg.Status -eq 409) {
        $created = $false
    } elseif ($reg.Status -eq 429) {
        Write-Warning ("Rate limit на регистрации $email (HTTP 429). Дождитесь окна лимита и повторите скрипт.")
        continue
    } elseif ($reg.Status -eq -1) {
        throw "Backend недоступен по адресу $ApiBase (регистрация $email): $($reg.ErrorText). Запустите backend и повторите."
    } else {
        throw "Регистрация $email не удалась: HTTP $($reg.Status) $($reg.ErrorText)."
    }

    # 2) Логин: даёт «истинный» accountId из БД, проверяет пароль и имя.
    $loginBody = @{ email = $email; password = $password } | ConvertTo-Json -Compress
    $login = Invoke-ApiPost "$ApiBase/api/auth/login" $loginBody

    if ($login.Status -eq 200) {
        $accountId = $login.Json.accountId
        if ($login.Json.displayName -ne $displayName) {
            Write-Warning ("Имя сохранилось/вернулось не так, как отправлено: '$displayName' -> '$($login.Json.displayName)'. Возможна порча кириллицы (файл должен быть в UTF-8 BOM, тело — байтами UTF-8).")
        }
    } elseif ($login.Status -eq 401 -and -not $created) {
        Write-Warning "Почта $email уже занята ДРУГИМ паролем — аккаунт не трогаю, роли не выдаю."
        $results.Add([pscustomobject]@{
            Label       = $label
            Email       = $email
            Password    = $password
            DisplayName = $displayName
            Roles       = '-'
            AccountId   = '-'
            Status      = 'пропущен: почта занята другим паролем'
        })
        continue
    } elseif ($login.Status -eq 429) {
        Write-Warning ("Rate limit на входе $email (HTTP 429). Дождитесь окна лимита и повторите скрипт.")
        continue
    } else {
        throw "Вход $email не удался: HTTP $($login.Status) $($login.ErrorText)."
    }

    # 3) Довыдать роли (идемпотентно: PK account_roles — (account_id, role_code)).
    foreach ($role in $roles) {
        $sql = "INSERT INTO users.account_roles(account_id, role_code) VALUES ('$accountId', '$role') ON CONFLICT DO NOTHING;"
        Invoke-PsqlInsert $sql
    }

    $status = if ($created) { 'создан' } else { 'существовал' }
    Write-Host ("  accountId: {0}" -f $accountId)
    Write-Host ("  имя: {0}; статус: {1}; роли: {2}" -f $displayName, $status, ($roles -join ', '))

    $results.Add([pscustomobject]@{
        Label       = $label
        Email       = $email
        Password    = $password
        DisplayName = $displayName
        Roles       = ($roles -join ', ')
        AccountId   = $accountId
        Status      = $status
    })
}

# --- Сводка ------------------------------------------------------------------
Write-Host ""
Write-Host '=== Сводка демо-аккаунтов ==='
foreach ($r in $results) {
    Write-Host ("{0} — {1}" -f $r.Label, $r.Email)
    Write-Host ("  пароль: {0}" -f $r.Password)
    Write-Host ("  имя: {0}; accountId: {1}" -f $r.DisplayName, $r.AccountId)
    Write-Host ("  роли: {0}; статус: {1}" -f $r.Roles, $r.Status)
    Write-Host ""
}

Write-Host 'Что дальше:'
Write-Host '  - Врач (Иван Петров): войти в конструктор (создавать/публиковать опросы) и в кабинет аналитика (пациенты, назначение, аналитика).'
Write-Host '  - Пациенты: войти в мобильное приложение / кабинет пациента.'
Write-Host '  - Опросы создаются вручную в конструкторе (сид их не создаёт).'
