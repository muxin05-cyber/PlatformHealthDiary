---
name: hd-run-verification
description: Use to run the actual HealthDiary check commands (check-project, check-scoring, browser-check, verify.ps1, backend Gradle tests, db check-sql) and record the exact exit codes.
---

# hd-run-verification — выполнение проверок

Цель: запустить реальные команды проверки и зафиксировать фактические exit code и результат.

## Когда применять

После любой правки, или для снятия baseline перед изменением.

## Команды

(Полный список и ограничения — `docs/operations/verification.md`.)

- Полный прогон: `powershell -NoProfile -ExecutionPolicy Bypass -File tools/verify.ps1` (параметры `-SkipBrowser`, `-SkipBackend`, `-NodePath`).
- Конструктор: `node tools/check-project.mjs`, `node tools/check-scoring.mjs`, `node tools/browser-check.mjs http://127.0.0.1:8765`.
- Backend: `.\gradlew.bat --offline unitTest --console=plain`, `integrationTest`.
- DB: `python db/tools/check-sql.py`, `db/bootstrap.ps1` (не на рабочей/пользовательской базе).

## Результат

Список выполненных команд, фактический exit code каждой и краткий итог.

## Ограничения

- Не выдумывать команды и не выдавать «зелёный» без фактического прогона.
- Android unit-тесты в этой среде не стартуют (кириллица в пути) — фиксировать как «не выполнено/ограничение», а не «пройдено».
- Java-тесты требуют JDK/PostgreSQL; при отсутствии — указать «не выполнено».
