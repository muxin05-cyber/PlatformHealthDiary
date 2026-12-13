# mobile-platform — локальные правила

Компонент: Android-клиент (Kotlin / Jetpack Compose). Паспорт: `docs/architecture/components/mobile.md`.

## Стек

Kotlin 2.2.10, Jetpack Compose, AGP 9.1.0, Gradle 9.4.1, JDK 21.

## Хрупкие места (не нарушать без согласования)

- Порядок синхронизации: `complete` уходит только после приёма ответов; `401` не переводит ответы в `FAILED`; идемпотентность через `client_id`.
- Криптографическая изоляция данных по аккаунту; `allowBackup=false`; `AppIntegrity`; без демо/фиктивных опросов.
- `testBuild`-флаг по умолчанию включён; R8 выключен осознанно.

## Проверка

```powershell
.\gradlew.bat :app:assembleDebug --no-watch-fs
.\gradlew.bat :app:testDebugUnitTest   # в среде с кириллицей в пути тесты не стартуют (известное ограничение)
```

## Главные документы

`README.md` (главный).
