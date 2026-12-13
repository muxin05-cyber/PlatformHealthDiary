# Создание временного тестового аккаунта без порчи кириллицы.
#
# Зачем: Windows PowerShell 5.1 читает .ps1 и .json без BOM в ANSI-кодировке
# (CP1251), поэтому имя «Анна Петрова» в таком скрипте превращается в
# «РђРЅРЅР°» ещё до отправки, а Get-Content без -Encoding делает то же с
# UTF-8-файлом. Отдельная ловушка — Invoke-RestMethod с ContentType
# 'application/json' без charset: он отправляет строку как ASCII и заменяет
# кириллицу на «?????». Сервер получает уже испорченную строку и честно
# сохраняет её.
#
# Этот скрипт отправляет тело только байтами UTF-8 и декодирует ответ тоже
# как UTF-8, не полагаясь на кодировку консоли и на charset в заголовке
# ответа (старые сборки его не отдавали). Параметр -DisplayName передаётся
# из командной строки, поэтому кириллица не зависит от кодировки самого .ps1.
#
# Пример (Windows PowerShell 5.1 или PowerShell 7):
#   .\tools\create-test-account.ps1 `
#       -DisplayName "Анна Петрова" `
#       -Email "anna.test@healthdiary.local" `
#       -Password "TestPass123"
#
# Скрипт проверяет, что после входа сервер возвращает ровно то же имя
# (то есть оно сохранилось и расшифровалось без потерь). Удаление аккаунта:
#   DELETE /api/auth/account/{accountId} с телом {"password":"..."} и Bearer-токеном.
# Скрипт печатает accountId и token, если аккаунт нужно удалить тем же вызовом.

[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$DisplayName,

    [Parameter(Mandatory = $true)]
    [string]$Email,

    [Parameter(Mandatory = $true)]
    [string]$Password,

    [string]$BaseUrl = 'http://127.0.0.1:8080'
)

$ErrorActionPreference = 'Stop'

function Read-Utf8Json($response) {
    $stream = $response.RawContentStream
    if ($null -ne $stream) {
        $stream.Position = 0
        $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::UTF8)
        try {
            $text = $reader.ReadToEnd()
        } finally {
            $reader.Dispose()
        }
    } else {
        # PowerShell 7 / старый ответ без RawContentStream: Content уже строка,
        # но только если сервер объявил charset=UTF-8 (в текущей сборке — да).
        $text = [string]$response.Content
    }
    return ($text | ConvertFrom-Json)
}

function Invoke-JsonPost([string]$uri, [string]$json, [string]$token) {
    $headers = @{}
    if ($token) { $headers['Authorization'] = "Bearer $token" }

    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    return Invoke-WebRequest -UseBasicParsing -Method Post -Uri $uri `
        -ContentType 'application/json;charset=UTF-8' `
        -Headers $headers -Body $bytes
}

$registerBody = @{
    id          = [Guid]::NewGuid().ToString()
    email       = $Email
    password    = $Password
    displayName = $DisplayName
} | ConvertTo-Json -Compress

try {
    $register = Read-Utf8Json (Invoke-JsonPost "$BaseUrl/api/auth/register" $registerBody $null)
} catch {
    Write-Error ("Регистрация не удалась: " + $_.Exception.Message)
    exit 1
}

if (-not $register.accountId -or -not $register.token) {
    Write-Error 'Сервер не вернул accountId/token — проверьте ответ и логи сервера.'
    exit 1
}

# Повторный вход читает имя из users.users (а не эхо запроса), поэтому
# сравнение ловит порчу на пути «клиент → база → CryptoService → ответ».
$loginBody = @{ email = $Email; password = $Password } | ConvertTo-Json -Compress
try {
    $login = Read-Utf8Json (Invoke-JsonPost "$BaseUrl/api/auth/login" $loginBody $null)
} catch {
    Write-Error ("Вход не удался: " + $_.Exception.Message)
    exit 1
}

if ($login.displayName -ne $DisplayName) {
    Write-Error ("Имя сохранилось не так, как отправлено.`n" +
        "  отправлено: '$DisplayName'`n" +
        "  в базе:     '$($login.displayName)'`n" +
        "Проверьте, что имя в скрипте/файле читается как UTF-8: " +
        "у .ps1 нужен BOM, Get-Content — с -Encoding UTF8, curl — --data-binary @file.")
    exit 1
}

[ordered]@{
    accountId   = $register.accountId
    email       = $Email
    displayName = $login.displayName
    token       = $register.token
} | ConvertTo-Json -Compress
