# Запуск обоих локальных серверов HealthDiary в отдельных окнах.
#
# Откроет:
#   1) окно с backend (порт 8080);
#   2) окно с конструктором (порт 8765);
#   3) браузер с конструктором.
#
# Окна нельзя закрывать, пока идёт тестирование.

$ErrorActionPreference = 'Stop'

$repo = Split-Path -Parent $PSScriptRoot
$backendScript = Join-Path $PSScriptRoot 'start-backend.ps1'
$constructorScript = Join-Path $PSScriptRoot 'start-constructor.ps1'

Write-Host ''
Write-Host 'HealthDiary — запуск для тестирования' -ForegroundColor Cyan
Write-Host ''

Start-Process -FilePath 'powershell.exe' -ArgumentList "-NoExit -ExecutionPolicy Bypass -File `"$backendScript`""
Start-Sleep -Seconds 2
Start-Process -FilePath 'powershell.exe' -ArgumentList "-NoExit -ExecutionPolicy Bypass -File `"$constructorScript`""

Start-Sleep -Seconds 4

Write-Host 'Открываю конструктор в браузере…'
Start-Process 'http://127.0.0.1:8765'

$lanIp = (Get-NetIPConfiguration |
    Where-Object { $_.IPv4DefaultGateway -ne $null -and $_.NetAdapter.Status -eq 'Up' } |
    ForEach-Object { $_.IPv4Address.IPAddress } |
    Select-Object -First 1)
if (-not $lanIp) { $lanIp = '192.168.0.100' }

Write-Host ''
Write-Host 'Проверка для телефона (откройте в браузере телефона):' -ForegroundColor Green
Write-Host "  http://${lanIp}:8080/v3/api-docs"
Write-Host 'Если видите JSON — телефон и компьютер в одной сети и сервер доступен.'
Write-Host ''
Write-Host 'Два открытых окна PowerShell — это сервер и конструктор. Не закрывайте их до конца тестов.'
