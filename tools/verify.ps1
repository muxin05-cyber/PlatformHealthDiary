#requires -Version 5.1
<#
.SYNOPSIS
  Одна команда: все проверки проекта (статика, подсчёт баллов, браузер, тесты бэкенда).

.DESCRIPTION
  Заменяет «не забудь прогнать четыре команды вручную». Каждый шаг печатает свой итог,
  скрипт падает (exit 1), если упал хотя бы один шаг.

  Шаги:
    1. node tools/check-project.mjs   — синтаксис JS, CSS, ссылки, порядок модулей на страницах;
    2. node tools/check-scoring.mjs   — 42 самотеста движка подсчёта;
    3. node tools/browser-check.mjs   — 9 страниц в headless Chrome: исключения, ошибки консоли,
       сбои загрузки ресурсов, скриншоты (нужен статический сервер на 8765);
    4. node tools/audit-v293-check.mjs --no-shots — сценарная проверка правок v293
       (адрес/перезагрузка, «Запомнить меня», «Всё время», «Удалить из пациентов»,
       календарь, кнопка «Анализ от ИИ», лендинг) в том же headless Chrome;
    5. node tools/audit-v298-check.mjs — «Запросы N», карточка пациента без
       «Что сейчас» (данные пациента выше опросов, шапка без почты и без
       «Заметки», «Провести опрос», урна отдельной иконкой, компактный
       календарь, широкие графики динамики, поле шире на 15 %, ленивое
       монтирование графиков), одна кнопка «✦ ИИ-анализ» на основной странице
       пациента (0 на экране опроса), новое окно анализа (кольцо «Данные для
       анализа», общая картина, факты, гипотезы, ограничения, литература,
       AA, 1440/1024/390, тёмная тема, совместимость со старым форматом,
       ошибки 503/403/сеть), лендинг без дубля картинки с двумя разными
       превью, снимки docs/audit-v298;
    6. gradlew unitTest / integrationTest — Java-тесты бэкенда (нужны JDK 23 и PostgreSQL).

.PARAMETER SkipBrowser
  Не запускать браузерную проверку (нет Chrome или сервера).

.PARAMETER SkipBackend
  Не запускать Java-тесты (нет JDK или базы).

.PARAMETER NodePath
  Полный путь к node.exe, если node не в PATH.

.EXAMPLE
  .\tools\verify.ps1 -SkipBackend
#>
param(
    [switch]$SkipBrowser,
    [switch]$SkipBackend,
    [string]$NodePath = 'node'
)

$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if (-not (Get-Command $NodePath -ErrorAction SilentlyContinue)) {
    $fallback = 'C:\Users\Паша\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin\node.exe'
    if (Test-Path -LiteralPath $fallback) { $NodePath = $fallback }
}

$failures = @()

function Step([string]$Name, [scriptblock]$Action) {
    Write-Host ""
    Write-Host "── $Name" -ForegroundColor Cyan
    & $Action
    if ($LASTEXITCODE -ne 0) {
        $script:failures += $Name
        Write-Host "   ПРОВАЛ ($Name), код $LASTEXITCODE" -ForegroundColor Red
    }
}

Step 'check-project' { & $NodePath 'tools/check-project.mjs' }
Step 'check-scoring' { & $NodePath 'tools/check-scoring.mjs' }

if (-not $SkipBrowser) {
    $server = $null
    $started = $false
    try {
        $probe = Invoke-WebRequest -Uri 'http://127.0.0.1:8765/index.html' -UseBasicParsing -TimeoutSec 2
        if ($probe.StatusCode -ne 200) { throw 'нет 200' }
    } catch {
        $python = (Get-Command python -ErrorAction SilentlyContinue).Source
        if ($python) {
            $server = Start-Process -FilePath $python -ArgumentList '-m', 'http.server', '8765', '--bind', '127.0.0.1', '--directory', 'HealthDiary_Constructor' -PassThru -WindowStyle Hidden
            $started = $true
            Start-Sleep -Seconds 2
        }
    }
    Step 'browser-check' { & $NodePath 'tools/browser-check.mjs' 'http://127.0.0.1:8765' }
    Step 'audit-v293' { & $NodePath 'tools/audit-v293-check.mjs' 'http://127.0.0.1:8765' '--no-shots' }
    Step 'audit-v298' { & $NodePath 'tools/audit-v298-check.mjs' 'http://127.0.0.1:8765' }
    if ($started -and $server) { Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue }
}

if (-not $SkipBackend) {
    $gradlew = Join-Path $root 'backend-platform\gradlew.bat'
    if (-not (Test-Path -LiteralPath $gradlew)) {
        Write-Host "   пропуск: нет $gradlew" -ForegroundColor Yellow
    } elseif (-not (Get-Command java -ErrorAction SilentlyContinue) -and -not $env:JAVA_HOME) {
        Write-Host "   пропуск: нет JDK (JAVA_HOME/java)" -ForegroundColor Yellow
    } else {
        Push-Location (Join-Path $root 'backend-platform')
        Step 'backend unitTest' { & '.\gradlew.bat' --offline unitTest --console=plain }
        Step 'backend integrationTest' { & '.\gradlew.bat' --offline integrationTest --console=plain }
        Pop-Location
    }
}

Write-Host ""
if ($failures.Count -gt 0) {
    Write-Host ("ПРОВАЛЕНО: " + ($failures -join ', ')) -ForegroundColor Red
    exit 1
}
Write-Host 'ВСЁ ЧИСТО' -ForegroundColor Green
