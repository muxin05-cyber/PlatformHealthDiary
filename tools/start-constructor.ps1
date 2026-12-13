# Запуск статического конструктора HealthDiary на http://127.0.0.1:8765.
#
# Окно должно оставаться открытым. Закрыли окно — конструктор остановился.

$ErrorActionPreference = 'Stop'

$repo = Split-Path -Parent $PSScriptRoot
$server = Join-Path $PSScriptRoot 'serve-constructor.mjs'

Write-Host ''
Write-Host 'HealthDiary — запуск конструктора' -ForegroundColor Cyan
Write-Host ''

$busy = Get-NetTCPConnection -LocalPort 8765 -State Listen -ErrorAction SilentlyContinue
if ($busy) {
    Write-Host 'Порт 8765 уже занят — возможно, конструктор уже запущен.' -ForegroundColor Yellow
    Write-Host 'Откройте: http://127.0.0.1:8765'
    exit 0
}

# Сначала встроенный Node из DSH, затем обычный node из PATH.
$node = 'C:\Users\Паша\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin\node.exe'
if (-not (Test-Path $node)) {
    $node = 'node'
}

Write-Host "Node: $node"
Write-Host 'Конструктор: http://127.0.0.1:8765' -ForegroundColor Green
Write-Host ''

Set-Location $repo
& $node $server
