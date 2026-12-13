# backend-platform — локальные правила

Компонент: сервер (Spring Boot / Java / PostgreSQL). Паспорт: `docs/architecture/components/backend.md`.

## Стек

Spring Boot 3.3.0, Java 23, PostgreSQL, Gradle wrapper 8.14.3 (Spring Boot 3.3.0 несовместим с Gradle 9).

## Хрупкие места (не трогать без согласования)

- `CryptoService`, `TokenHasher`, `PasswordHasher`, `ApiAuthFilter`, `TokenService`, `RateLimitFilter`, `SchemaVerifier`, `ScheduleTime`.
- API/JSON, тексты ошибок, коды ответов, схема БД, формат `definition`.
- `APP_CRYPTO_EMAIL_HASH_KEY` задаётся один раз и не меняется; секреты — только env/`.env` (не коммитить).

## Проверка

```powershell
.\gradlew.bat --offline unitTest --console=plain
.\gradlew.bat --offline integrationTest --console=plain   # нужна healthdiary_test (db/bootstrap.ps1)
```

## Главные документы

`README.md` (главный), `docs/deployment.md`, `docs/precloud-readiness.md`, `docs/backend-api-plan.md`, `docs/backend-refactor-plan.md`.
