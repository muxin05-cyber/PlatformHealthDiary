# Запуск backend HealthDiary для локального тестирования.
#
# Что делает:
#   1) проверяет, что мы находимся в репозитории и есть backend-platform/.env;
#   2) проверяет, не занят ли порт 8080;
#   3) запускает Spring Boot в профиле dev (база DB, ключи из .env).
#
# Окно должно оставаться открытым. Закрыли окно — сервер остановился.

$ErrorActionPreference = 'Stop'

$repo = Split-Path -Parent $PSScriptRoot
$backend = Join-Path $repo 'backend-platform'

Write-Host ''
Write-Host 'HealthDiary — запуск сервера (backend)' -ForegroundColor Cyan
Write-Host "Каталог: $backend"
Write-Host ''

if (-not (Test-Path (Join-Path $backend 'gradlew.bat'))) {
    Write-Host "ОШИБКА: не найден $backend\gradlew.bat" -ForegroundColor Red
    Write-Host 'Запустите скрипт из папки tools внутри репозитория HealthDiary.'
    exit 1
}

if (-not (Test-Path (Join-Path $backend '.env'))) {
    Write-Host 'ОШИБКА: нет файла backend-platform\.env с ключами шифрования.' -ForegroundColor Red
    Write-Host 'Скопируйте .env.example в .env и заполните APP_CRYPTO_KEY и APP_CRYPTO_EMAIL_HASH_KEY.'
    Write-Host 'Подробности — backend-platform\README.md.'
    exit 1
}

$busy = Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue
if ($busy) {
    Write-Host 'Порт 8080 уже занят — возможно, сервер уже запущен.' -ForegroundColor Yellow
    Write-Host 'Проверьте: http://127.0.0.1:8080/v3/api-docs'
    Write-Host 'Если это другой процесс, закройте его и запустите скрипт снова.'
    exit 0
}

$env:JAVA_HOME = 'C:\Users\Паша\.jdks\corretto-23.0.2'
$env:GRADLE_USER_HOME = 'C:\gradle-home'

Set-Location $backend

$lanIp = (Get-NetIPConfiguration |
    Where-Object { $_.IPv4DefaultGateway -ne $null -and $_.NetAdapter.Status -eq 'Up' } |
    ForEach-Object { $_.IPv4Address.IPAddress } |
    Select-Object -First 1)
if (-not $lanIp) { $lanIp = '192.168.0.100' }

Write-Host 'Сервер: http://127.0.0.1:8080' -ForegroundColor Green
Write-Host "Для телефона: http://${lanIp}:8080 (актуальный IP этого компьютера)"
Write-Host 'Первый запуск может занять 10–20 секунд.'
Write-Host ''

& .\gradlew.bat bootRun --args="--spring.profiles.active=dev" --no-watch-fs
