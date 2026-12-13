# Развёртывание HealthDiary по HTTPS

> **Новичку — начните с `docs/deployment-beginner.md`.** Это тот же процесс, но
> по шагам с объяснением «зачем» и проверками после каждого шага. Этот документ —
> полный технический справочник (альтернативы, детали, обоснования решений).

Пошаговый гайд для администратора: один VPS, PostgreSQL, Spring Boot за
nginx, статический конструктор и API на **одном адресе**, release-сборка
мобильного приложения.

**Границы этой инструкции.** Домен, DNS-записи и TLS-сертификаты этой
задачей не создаются: это действия владельца. Всюду ниже используется рабочий
плейсхолдер `healthdiary-test.ru` — домен ещё **не куплен**, записей нет.
Либо зарегистрируйте домен (§3) и настройте A-запись, либо собирайте
приложение с другим адресом (`-PreleaseApiBaseUrl=...`). Локально проверены
только те шаги, которые не требуют реального домена: тесты, сборка APK, старт
backend в профиле `prod` на локальном порту.

Все примеры — для Ubuntu 24.04 и путей из этого репозитория. Замените
`healthdiary-test.ru` на свой домен, если он другой.

---

## 1. Что получится в итоге

```
Интернет
  │  HTTPS 443
  ├── healthdiary-test.ru ───────► nginx ──┬── /      → статика HealthDiary_Constructor
  │                                        │   /api/   → 127.0.0.1:8080  Spring Boot (prod)
  │                                        │                  │
  │                                        │                  └── PostgreSQL 127.0.0.1:5432
  └── мобильное приложение ──────► https://healthdiary-test.ru/api/  (release APK)
```

> **Решение от 02.11.2026: один адрес на всё.** Отдельные поддомены
> `api.` / `constructor.` не нужны: `nginx` отдаёт статику на `/`, а `/api`
> проксирует на backend. Так у фронтенда и API один origin — CORS не нужен,
> `APP_CORS_ORIGINS` может остаться пустым, а SPA обращается к `/api`
> относительным путём. Имя `healthdiary-test.ru` — рабочее (домен ещё не
> куплен, замените на свой).

- Backend слушает **только localhost**: наружу его выставляет nginx.
- TLS завершается на nginx; сертификаты — Let's Encrypt через `certbot`.
- CORS API при одном origin не нужен (`APP_CORS_ORIGINS` пустой).
- Rate limit считает клиента по `X-Forwarded-For`, потому что прокси
  перезаписывает этот заголовок; без прокси доверять заголовку нельзя.

---

## 2. Требования

| Что | Значение |
|---|---|
| VPS | 2 vCPU, **4 ГБ RAM** (минимум), 2 ГБ swap, 20+ ГБ SSD |
| ОС | Ubuntu 24.04 LTS |
| JDK | **23** (проект собран toolchain'ом 23; на 21 `bootJar` не соберётся) |
| PostgreSQL | 16 (из репозитория Ubuntu) или 18 (PGDG) |
| Домены | один адрес (например, `healthdiary-test.ru`) — A-запись на IP VPS |
| Прокси | **nginx + certbot** (решение от 02.11.2026; Caddy — только как альтернатива, см. §10) |

Модели (ONNX-эмбеддинги ≈ 2,6 ГБ) на сервере **не нужны**: Spring AI и Qdrant
из зависимостей убраны, RAG-слой не используется (см. раздел 8). 4 ГБ RAM
хватает backend с heap 1–1,5 ГБ, но swap всё равно добавьте — он страхует от
OOM при пиковых нагрузках на сборку и на PostgreSQL:

```bash
sudo fallocate -l 2G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
```

Firewall — только 22, 80, 443. Порт 8080 наружу **не открывать**:

```bash
sudo ufw default deny incoming
sudo ufw allow 22/tcp
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw enable
```

---

## 3. Домены и DNS

1. Зарегистрируйте домен у **российского** регистратора (reg.ru, Timeweb,
   Beget, R01, RU-CENTER) — `.ru` требует паспортных данных и делается 1–2 дня.
2. Создайте **одну** A-запись на IP VPS:

   | Имя | Тип | Значение |
   |---|---|---|
   | `@` (или `www`) | A | IP VPS |

3. Проверьте снаружи:

   ```bash
   dig +short healthdiary-test.ru
   ```

Сертификат выпускает `certbot` (§10, вариант B). До этого шага HTTPS не
поднимется: ACME-проверка Let's Encrypt требует, чтобы домен уже резолвился на
этот сервер и порт 80 был доступен.

---

## 4. Пользователь и каталоги

```bash
sudo adduser --system --group --home /opt/healthdiary --shell /usr/sbin/nologin healthdiary
sudo mkdir -p /opt/healthdiary /etc/healthdiary /srv/healthdiary/constructor
sudo chown -R healthdiary:healthdiary /opt/healthdiary

# репозиторий (приватный — доступ по deploy-ключу)
sudo -u healthdiary git clone <URL-репозитория> /opt/healthdiary/repo
```

Дальше `APP_DIR=/opt/healthdiary/repo/backend-platform`,
`CONSTRUCTOR_DIR=/srv/healthdiary/constructor`.

---

## 5. JDK 23 и PostgreSQL

JDK 23 (Corretto — тот же дистрибутив, что в локальном окружении):

```bash
cd /tmp
curl -fsSLO https://corretto.aws/downloads/latest/amazon-corretto-23-x64-linux-jdk.deb
sudo dpkg -i amazon-corretto-23-x64-linux-jdk.deb
/usr/lib/jvm/java-23-amazon-corretto/bin/java -version
```

Альтернатива — Temurin 23 из репозитория Adoptium; важно только, чтобы
`java -version` был 23.

PostgreSQL 16:

```bash
sudo apt update
sudo apt install -y postgresql postgresql-contrib
sudo systemctl enable --now postgresql
```

PostgreSQL 18 (если нужна именно 18): подключите PGDG-репозиторий
(`postgresql-common` + `apt install postgresql-18`). Порядок миграций от версии
сервера не зависит, а `db/schema_current.sql` грузится любым psql 13+ на сервер
PostgreSQL 12+ (из снимка убраны метакоманды psql 18 `\restrict`/`\unrestrict`
и `SET transaction_timeout`). То есть на Ubuntu 24.04 штатных PostgreSQL 16 и
psql 16 достаточно.

---

## 6. База данных

```bash
sudo -u postgres psql -v ON_ERROR_STOP=1 <<'SQL'
CREATE ROLE healthdiary LOGIN PASSWORD 'ЗАМЕНИТЕ-НА-ДЛИННЫЙ-ПАРОЛЬ';
CREATE DATABASE healthdiary OWNER healthdiary ENCODING 'UTF8';
SQL
```

`application.properties` по умолчанию смотрит в базу `DB`. В проде база
называется `healthdiary`, поэтому в `backend.env` (шаг 7) обязательно
задайте `SPRING_DATASOURCE_URL` — этот env перекрывает
`spring.datasource.url`.

Проверка подключения:

```bash
PGPASSWORD='...' psql -h 127.0.0.1 -U healthdiary -d healthdiary -c 'select current_database();'
```

### Схема: пустую базу поднимает снимок, работающую — миграции

У схемы два разных пути, и путать их нельзя:

| Что | Для какой базы | Как |
|---|---|---|
| **снимок `db/schema_current.sql`** | **пустая** (новый сервер) | `db/bootstrap.sh` — создаёт базу при необходимости, применяет снимок и проверяет ключевые объекты |
| **миграции `16`–`23`** (и следующие) | уже работающая, созданная раньше | `psql -v ON_ERROR_STOP=1 -f db/migrations/NN_*.sql` по номерам, по одному разу |
| миграции `01`–`15` | **только история** | на пустой базе **не применяются**: `01_registry_core.sql` падает на первой строке — `psql:db/migrations/01_registry_core.sql:35: ОШИБКА: схема "surveys" не существует` (exit 3): базовых таблиц нет ни в одной миграции |

Новый сервер (пустая база) — одна команда из корня репозитория:

```bash
cd /opt/healthdiary/repo
export PGPASSWORD='<пароль healthdiary из шага 6>'
DB_USER=healthdiary ./db/bootstrap.sh -d healthdiary
```

Проверьте, что клиент psql — 18.x (`psql --version`); если в системе остался
`psql` 16, вызовите `/usr/lib/postgresql/18/bin/psql` или поставьте
`postgresql-client-18`. Скрипт работает неинтерактивно: создаст базу, если её
нет, откажется работать с непустой базой без `--force`, применит снимок схемы
(`ON_ERROR_STOP=1`, `PGCLIENTENCODING=UTF8`), заполнит справочники и напечатает
счётчики — 60 таблиц, 6 представлений, 154 индекса, 45 функций, 15 словарей /
85 строк — плюс проверку 8 таблиц и 5 колонок из `SchemaVerifier`.

Вторым шагом bootstrap применяет `db/reference_data.sql` — **15 справочников,
85 строк** (`access_levels`, `survey_categories`, `question_type_registry`,
`respondent_kinds`, `scoring_modes`, `formula_modes`, `missing_policies`,
`rights_statuses`, `reverse_modes`, `schedule_modes`, `assignment_policies`,
`category_labels`, `question_type_aliases`, `edge_origins`,
`media_owner_kinds`). Без них создание опроса падало бы на внешнем ключе
`survey_templates_access_level_fk` («Ключ (access_level)=(assigned) отсутствует в
таблице access_levels»). Файл идемпотентен (`ON CONFLICT DO NOTHING`), значения —
копия рабочей БД; как пересобрать — `db/README.md`, раздел «Справочники для
пустой базы». Итог — **рабочая пустая база**: схема и справочники на месте,
вход, профиль, создание и публикация опроса работают, демо-данных и
персональных данных в ней нет.

Обновление работающей базы (только новые миграции, по номерам):

```bash
cd /opt/healthdiary/repo
export PGPASSWORD='...'
PSQL=$(command -v psql)
$PSQL -h 127.0.0.1 -U healthdiary -d healthdiary -v ON_ERROR_STOP=1 \
  -f db/migrations/16_answers_client_id.sql   # и далее 17, 18, … в порядке номеров
$PSQL -h 127.0.0.1 -U healthdiary -d healthdiary -v ON_ERROR_STOP=1 \
  -f db/migrations/zz_verify.sql
```

- `22_hashed_sessions.sql` **удаляет все строки сессий** — все выданные
  ранее токены перестают действовать, пользователи входят заново.
- `00_preflight.sql` — только диагностика для существующей базы: сохраните его
  вывод (в нём определения CHECK, которые часть 13 удаляет).
- `db/schema_current.sql` на базу с данными не накатывается: объекты создаются
  с нуля и уже существуют. Пересобирать снимок (после новых миграций) нужно
  из работающей базы: `pg_dump --schema-only --no-owner --no-privileges`.
- Перед миграциями на существующей базе сделайте бэкап (раздел 15).

### Перенос существующих данных (demo)

Если нужно перенести локальную базу с демо-аккаунтами, а не начинать с нуля:

- `APP_CRYPTO_EMAIL_HASH_KEY` должен совпасть с тем, каким посчитаны
  `users.accounts.email_hash` в переносимой базе, иначе вход не найдёт аккаунт;
- `APP_CRYPTO_KEY` должен совпасть с ключом, которым зашифрованы поля, иначе
  имена, email, профиль и ответы не расшифруются;
- для **новой** боевой базы оба ключа генерируются заново и должны быть
  **разными** (см. шаг 7).

Демо-логины локального стенда: `demo@healthdiary.ru / Demo12345`,
`patient@healthdiary.ru / Patient12345`. В боевой базе создайте свои аккаунты;
пароли демо нигде не публикуйте.

---

## 7. Секреты: `/etc/healthdiary/backend.env`

Сгенерируйте два **разных** ключа по 32 случайных байта (base64):

```bash
openssl rand -base64 32   # APP_CRYPTO_KEY
openssl rand -base64 32   # APP_CRYPTO_EMAIL_HASH_KEY
```

- `APP_CRYPTO_KEY` — AES-256-GCM для полей в БД. Можно ротировать.
- `APP_CRYPTO_EMAIL_HASH_KEY` — HMAC email; **задаётся один раз и не
  меняется**: от него считается `users.accounts.email_hash`, по которому
  ищется аккаунт при входе. Смена ключа закроет вход всем аккаунтам.
- Ключи **не** равны друг другу: иначе ротация ключа шифрования сломает вход.

Ключ GigaChat (`GIGACHAT_AUTH_KEY`) — из личного кабинета GigaChat. Пустое
значение допустимо: приложение стартует, Советчик отвечает
`503 «GigaChat не настроен»`.

Создайте файл:

```bash
sudo install -m 600 -o root -g root /dev/null /etc/healthdiary/backend.env
sudo nano /etc/healthdiary/backend.env
```

Содержимое (без кавычек, по одной переменной на строку):

```dotenv
APP_CRYPTO_KEY=<base64-32-байта>
APP_CRYPTO_EMAIL_HASH_KEY=<другие-base64-32-байта>
GIGACHAT_AUTH_KEY=<ключ-или-пусто>
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/healthdiary
DB_USER=healthdiary
DB_PASSWORD=<пароль-из-шага-6>
# один origin, фронт обращается к /api относительно своего адреса,
# поэтому CORS не нужен — переменную можно не задавать вовсе
APP_CORS_ORIGINS=
TRUST_FORWARDED_FOR=true
SERVER_ADDRESS=127.0.0.1
```

Права проверить:

```bash
sudo chmod 600 /etc/healthdiary/backend.env
sudo chown root:root /etc/healthdiary/backend.env
sudo ls -l /etc/healthdiary/backend.env   # -rw------- root root
```

Если в пароле БД есть `#`, пробелы или кавычки, заключите значение в двойные
кавычки (`DB_PASSWORD="..."`) — так требует формат systemd `EnvironmentFile`.
Base64-ключи в кавычках не нуждаются.

Файл читает systemd (PID 1) до сброса прав, поэтому `root:root 600`
работает, а процесс backend (пользователь `healthdiary`) секретов с диска
прочитать не может. В git файл не попадает — это путь вне репозитория.
`backend-platform/.env` в проде **не используется**: импорт `.env` объявлен
только в `application-dev.properties`.

---

## 8. RAG/эмбеддинги отключены: ONNX-модели и Qdrant не нужны

**Ничего копировать на сервер не нужно.** Spring AI (локальные ONNX-эмбеддинги
MiniLM) и Qdrant vector store удалены из `build.gradle`, блок `spring.ai.*`
убран из `application.properties`, мёртвый код `org.backend.rag.embedding`
удалён: RAG-слой не вызывался живым кодом, но требовал ~2,6 ГБ моделей в
рабочем каталоге и подключение к Qdrant при каждом старте.

- `backend-platform/models/` (`minilm/model.onnx` ≈ 450 МБ,
  `minilm/tokenizer.json` ≈ 16 МБ) и `backend-platform/model_fp32.onnx.data`
  (≈ 2,1 ГБ) приложением **не открываются**. Файлы в git не лежат
  (`.gitignore`: `models/`, `*.onnx`, `*.onnx.data`); в деплое их можно
  не переносить и не хранить.
- Пути в `application.properties` больше не относительные: относительных
  путей к моделям нет вовсе. `WorkingDirectory` сервиса остаётся нужен из-за
  `./media` (картинки вопросов) и `./.env` в dev.
- Каталог `models/cache` создавать не нужно — кэша эмбеддингов нет.
- Советчик (`POST /api/helper/advice`) работает через `chat.giga` и от
  эмбеддингов не зависит: без `GIGACHAT_AUTH_KEY` он отдаёт `503`, остальное
  приложение работает как обычно.

Если RAG понадобится позже, зависимости и конфигурацию возвращают отдельной
задачей (список — в `backend-platform/README.md`, раздел «RAG/эмбеддинги
отключены»), и только тогда модели кладут на сервер и добавляют
`models/cache` в `ReadWritePaths`.

---

## 9. Сборка backend и systemd

Сборка на сервере (нужен JDK 23 и доступ к Maven Central при первой сборке):

```bash
cd /opt/healthdiary/repo/backend-platform
export JAVA_HOME=/usr/lib/jvm/java-23-amazon-corretto
./gradlew bootJar --no-watch-fs
ls -lh build/libs/backend-platform-1.0-SNAPSHOT.jar
```

Gradle wrapper в backend закреплён на **8.14.3**: Spring Boot 3.3.0 не
совместим с Gradle 9 — `bootJar` падает с
`NoSuchMethodError: CopyProcessingSpec.getDirMode()`. Не поднимайте wrapper
без обновления Spring Boot; на Gradle 9.4.1 задача `bootJar` не собирает
исполняемый jar (проверено).

Альтернатива: собрать на CI/локально и скопировать jar. Модели, `media/`
и кэш в jar не входят — они лежат рядом.

Юнит-тесты (не обязательны на сервере, полезны после обновления):

```bash
./gradlew unitTest --no-watch-fs   # ожидается 45/45 (v162)
```

### systemd-юнит

```bash
sudo nano /etc/systemd/system/healthdiary.service
```

```ini
[Unit]
Description=HealthDiary backend (Spring Boot, prod)
After=network-online.target postgresql.service
Wants=network-online.target

[Service]
Type=simple
User=healthdiary
Group=healthdiary
WorkingDirectory=/opt/healthdiary/repo/backend-platform
EnvironmentFile=/etc/healthdiary/backend.env
ExecStart=/usr/lib/jvm/java-23-amazon-corretto/bin/java \
  -Xms256m -Xmx1024m -XX:MaxMetaspaceSize=384m \
  -XX:+ExitOnOutOfMemoryError \
  -jar /opt/healthdiary/repo/backend-platform/build/libs/backend-platform-1.0-SNAPSHOT.jar \
  --spring.profiles.active=prod
Restart=on-failure
RestartSec=5
SuccessExitStatus=143
TimeoutStopSec=30
KillSignal=SIGTERM

# ресурсы и изоляция
MemoryMax=3400M
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/opt/healthdiary/repo/backend-platform/media

[Install]
WantedBy=multi-user.target
```

Пояснения:

- `WorkingDirectory` — из него читается относительный путь `./media` (и
  `./.env` в dev), и только в нём (плюс `ReadWritePaths`) сервис может писать.
  Каталогов с ONNX-моделями и кэшем эмбеддингов больше нет: RAG отключён.
- `--spring.profiles.active=prod` включает `application-prod.properties`:
  `server.forward-headers-strategy=framework`, origin'ы конструктора и
  доверие `X-Forwarded-For`.
- `SERVER_ADDRESS=127.0.0.1` из env — backend не слушает внешний интерфейс.
- `MemoryMax=3400M` оставляет место ОС на 4 ГБ VPS. Если контейнер/сервис
  убивается по памяти (`dmesg | grep -i oom`), увеличьте RAM/swap или
  уменьшите `-Xmx`; нативная память ONNX-модели (~2,1 ГБ) больше не
  расходуется — приложение держит порядка 300–500 МБ RSS.
- `ProtectSystem=strict` делает `/opt` read-only; каталог `media/` должен
  существовать **до** старта:

  ```bash
  sudo -u healthdiary mkdir -p /opt/healthdiary/repo/backend-platform/media
  ```

Запуск:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now healthdiary
sudo systemctl status healthdiary --no-pager
sudo journalctl -u healthdiary -n 100 --no-pager
```

В логе старта должно быть:

```
Crypto keys: current=<keyId>, total=1, emailHash=separate
Tomcat started on port 8080
```

`emailHash=separate` — подтверждение, что ключи разные. `same-as-current` в
проде — ошибка конфигурации.

Проверка, что профиль prod **не** читает dev-`.env`: остановите сервис,
уберите `APP_CRYPTO_KEY` из `backend.env` (в копии файла!) и запустите вручную —
приложение должно упасть с `IllegalStateException: app.crypto.key не задан`,
а не подхватить ключ из `backend-platform/.env`. Верните переменную.

---

## 10. Обратный прокси

> **Решение от 02.11.2026 (российский стенд): берём вариант B — nginx.** Причина: Caddy
> ставится из зарубежного репозитория `dl.cloudsmith.io`, а nginx и `certbot` есть в
> репозиториях самого дистрибутива. Вариант A оставлен ниже как справка и для случая, когда
> Caddy уже стоит на площадке. Обоснование и требования к площадке —
> `docs/precloud-readiness.md`, раздел P0-7.

### Вариант A — Caddy (справка; не выбран)

Установка — из зарубежного репозитория (причина отказа в блокquote выше):

```bash
sudo apt install -y debian-keyring debian-archive-keyring apt-transport-https curl
curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/gpg.key' \
  | sudo gpg --dearmor -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
curl -1sLf 'https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt' \
  | sudo tee /etc/apt/sources.list.d/caddy-stable.list
sudo apt update && sudo apt install -y caddy
```

Если Caddy уже стоит на площадке, тот же «один адрес на всё» выглядит так
(`/etc/caddy/Caddyfile`):

```caddyfile
healthdiary-test.ru {
    encode zstd gzip

    header {
        Strict-Transport-Security "max-age=31536000; includeSubDomains"
        -Server
    }

    # API на /api/, префикс сохраняется (без strip_prefix).
    handle /api/* {
        # 25 МБ с запасом на большие определения опросов.
        request_body {
            max_size 25MB
        }

        reverse_proxy 127.0.0.1:8080 {
            # ВАЖНО: перезаписываем X-Forwarded-For, а не дописываем.
            # Иначе клиент подставит свой адрес первым и обойдёт rate limit.
            header_up X-Forwarded-For {remote_host}
            header_up X-Forwarded-Proto {scheme}
            header_up X-Forwarded-Host {host}
        }
    }

    handle {
        root * /srv/healthdiary/constructor
        file_server
    }
}
```

```bash
sudo systemctl reload caddy
sudo journalctl -u caddy -n 50 --no-pager
```

Caddy сам получит сертификаты Let's Encrypt при первом HTTPS-запросе
(нужны открытые 80/443 и резолвящийся домен).

### Вариант B — nginx + certbot

```bash
sudo apt install -y nginx certbot python3-certbot-nginx
```

`/etc/nginx/sites-available/healthdiary`:

```nginx
# Один адрес на всё: статика на «/», API на «/api/».
server {
    listen 80;
    listen [::]:80;
    server_name healthdiary-test.ru;
    return 301 https://$host$request_uri;
}

server {
    listen 443 ssl http2;
    listen [::]:443 ssl http2;
    server_name healthdiary-test.ru;

    # сертификаты подставит certbot (см. ниже)
    ssl_certificate     /etc/letsencrypt/live/healthdiary-test.ru/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/healthdiary-test.ru/privkey.pem;

    client_max_body_size 25m;
    server_tokens off;

    add_header Strict-Transport-Security "max-age=31536000; includeSubDomains" always;

    root /srv/healthdiary/constructor;
    index index.html;

    # Backend. Префикс /api сохраняется: proxy_pass без пути в конце.
    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;

        proxy_set_header Host              $host;
        proxy_set_header X-Real-IP         $remote_addr;
        # ВАЖНО: перезапись, а не $proxy_add_x_forwarded_for.
        proxy_set_header X-Forwarded-For   $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-Host  $host;

        proxy_connect_timeout 10s;
        proxy_read_timeout    120s;
        proxy_send_timeout    120s;
    }

    # Конструктор — обычная статика.
    location / {
        try_files $uri $uri/ =404;
    }
}
```

```bash
sudo ln -s /etc/nginx/sites-available/healthdiary /etc/nginx/sites-enabled/healthdiary
sudo rm -f /etc/nginx/sites-enabled/default
sudo nginx -t
sudo systemctl reload nginx
sudo certbot --nginx -d healthdiary-test.ru
```

`$proxy_add_x_forwarded_for` **не используйте** при
`TRUST_FORWARDED_FOR=true`: он дописывает клиентский заголовок к цепочке, и
первым окажется адрес, который прислал клиент. Нужен именно
`$remote_addr` — значение, которое видит сам прокси.

### Сжатие, кэш и HTTP/2 для статики конструктора

Блок ниже — **рекомендация**: в конфигурацию из §10 он по умолчанию не входит, применяйте
после того, как стенд поднят и сняты замеры. Зачем: конструктор целиком весит
≈ 3 МБ (CSS 1,07 МБ + JS 1,84 МБ), из них `css/08…css` — 0,65 МБ, а
`js/app-auth-and-roles.js` — 0,6 МБ. Без gzip/brotli эти мегабайты уходят как есть,
и на медленном канале именно они, а не картинки, определяют время загрузки.

```nginx
    # ── Сжатие ──────────────────────────────────────────────────────────
    # gzip есть в пакете nginx; brotli — отдельный модуль
    # (apt install libnginx-mod-brotli), поэтому он закомментирован.
    gzip on;
    gzip_comp_level 6;
    gzip_min_length 512;
    gzip_proxied any;
    gzip_vary on;
    gzip_types text/plain text/css text/javascript application/javascript
               application/json application/xml image/svg+xml;

    # brotli on;
    # brotli_comp_level 6;
    # brotli_min_length 512;
    # brotli_types text/css text/javascript application/javascript
    #              application/json image/svg+xml;

    # ── Кэш статики ─────────────────────────────────────────────────────
    # HTML — всегда ревалидация (ETag/Last-Modified): правки видны сразу.
    location ~* \.html$ {
        etag on;
        add_header Cache-Control "no-cache" always;
        try_files $uri =404;
    }

    # CSS/JS — тоже no-cache + ETag (304, если файл не менялся).
    # В проекте нет хешей в именах файлов (нет сборщика), поэтому
    # «immutable на год» здесь опасен: закэшированный js переживёт выкладку.
    location ~* \.(css|js)$ {
        etag on;
        add_header Cache-Control "no-cache" always;
        try_files $uri =404;
    }

    # Картинки (.webp/.jpg/.png/.svg) — 30 дней.
    location ~* \.(png|jpe?g|webp|gif|svg|ico)$ {
        etag on;
        add_header Cache-Control "public, max-age=2592000" always;
        try_files $uri =404;
    }

    # Шрифты — 1 год immutable. Файлов шрифтов в конструкторе сейчас нет
    # (используются системные: Segoe UI, Georgia, Palatino Linotype —
    # гугл-шрифты не подключаются), правило на будущее.
    location ~* \.(woff2?|ttf|otf)$ {
        etag on;
        access_log off;
        add_header Cache-Control "public, max-age=31536000, immutable" always;
        try_files $uri =404;
    }
```

Что учесть:

- Регулярные `location ~*` приоритетнее обычных префиксных, поэтому `location /`
  их не перебивает. Если у `/api/` когда-нибудь появятся пути, оканчивающиеся на
  `.json`/`.js`/`.css`, замените префикс на `location ^~ /api/` — `^~` отключает
  регулярки для этого префикса.
- HTTP/2: в конфигурации выше `listen 443 ssl http2`. В nginx 1.25.1+ форма
  `listen … http2` устарела — там пишут отдельную директиву `http2 on;`.
- Проверка после `nginx -t && systemctl reload nginx`:

```bash
# сжатие: должен появиться content-encoding
curl -sSI -H 'Accept-Encoding: br,gzip' https://healthdiary-test.ru/js/app-auth-and-roles.js \
  | grep -iE 'content-encoding|content-length|cache-control'
# HTML ревалидируется, картинки кэшируются на 30 дней
curl -sSI https://healthdiary-test.ru/index.html      | grep -i cache-control
curl -sSI https://healthdiary-test.ru/create-bg.webp  | grep -i cache-control
# повторный запрос к css → 304 Not Modified
curl -sSI -H 'If-None-Match: "<etag>"' https://healthdiary-test.ru/css/01-core-dashboard-builder.css | head -1
```

### HSTS и проверка TLS

HSTS уже в конфигурации выше. После первого успешного HTTPS-запроса:

```bash
curl -sSI https://healthdiary-test.ru/api/surveys | grep -i strict-transport-security
curl -sS  https://healthdiary-test.ru/ | head -5          # статика конструктора
openssl s_client -connect healthdiary-test.ru:443 -servername healthdiary-test.ru \
  </dev/null 2>/dev/null | openssl x509 -noout -subject -dates
```

Если backend слушает внешний интерфейс (проверка, что нет):

```bash
ss -ltnp | grep 8080
# ожидается 127.0.0.1:8080, а не 0.0.0.0:8080 / [::]:8080
```

---

## 11. CORS

API разрешает кросс-доменные запросы только origin'ам из
`app.cors.allowed-origins` (env `APP_CORS_ORIGINS`, через запятую).

**При одном адресе на всё (§10) CORS не нужен:** конструктор и API живут на
одном origin, браузер не делает cross-origin запросов. Оставьте
`APP_CORS_ORIGINS` пустым — пустое значение означает «ни одному чужому origin'у
не разрешено», и это желаемое поведение. Раздел оставлен для случая, когда вы
всё-таки разведёте фронт и API на разные имена (вариант с поддоменами).

Правила:

- origin указывается **точно** — со схемой, без завершающего `/` и без пути;
- несколько origin'ов — через запятую, пробелы вокруг запятых допустимы;
- пустое значение = кросс-доменные запросы не разрешены никому;
- тот же список используется при ответе `429` (`RateLimitFilter`), поэтому
  дублировать origin'ы в коде больше не нужно;
- cookie/credentials не используются, поэтому `allowCredentials` нет.

Проверка preflight (только если фронт и API на разных именах):

```bash
curl -si -X OPTIONS https://healthdiary-test.ru/api/auth/login \
  -H 'Origin: https://other-host.example' \
  -H 'Access-Control-Request-Method: POST' \
  -H 'Access-Control-Request-Headers: content-type' \
  | grep -i '^access-control-allow-origin'
```

Чужой origin в ответе `Access-Control-Allow-Origin` не появляется — на пустом
списке заголовка нет вовсе, и это правильно.

---

## 12. Rate limit за прокси

Лимиты (`RateLimitFilter`, окно 5 минут): `POST /api/auth/login` — 10,
`POST /api/auth/register` — 10, `POST /api/surveys/redeem` — 20 попыток на
адрес клиента. Ключ — `адрес:путь`.

`TRUST_FORWARDED_FOR=true` разрешён **только** если:

1. backend недоступен из интернета напрямую (шаг 2 и 10);
2. прокси **перезаписывает** `X-Forwarded-For` своим `$remote_addr`
   (`proxy_set_header X-Forwarded-For $remote_addr` в nginx,
   `header_up X-Forwarded-For {remote_host}` в Caddy);
3. нет других прокси/CDN перед этим, которые дописывают заголовок.

Только тогда backend берёт первый адрес `X-Forwarded-For` — это реальный
клиент. Если оставить `false`, за прокси все клиенты получат один IP прокси,
и лимит в 10 попыток станет общим на всех: массовые `429` при обычном входе.
Если включить `true` без перезаписи заголовка, клиент подставит любой адрес
первым и обойдёт лимит.

`server.forward-headers-strategy=framework` тоже умеет подменять
`request.getRemoteAddr()` значением из `X-Forwarded-For`. Код это учитывает:
при `TRUST_FORWARDED_FOR=false` `RateLimitFilter` разворачивает обёртки
запроса и берёт исходный адрес TCP-соединения, поэтому подделанный заголовок
не влияет на ключ (проверено: 11 входов с разными XFF дают 10×`401` + `429`).

Проверка после запуска (не на боевых аккаунтах, 11 заведомо неверных
входов; окно 5 минут):

```bash
for i in $(seq 1 11); do
  curl -s -o /dev/null -w "%{http_code}\n" -X POST https://healthdiary-test.ru/api/auth/login \
    -H 'Content-Type: application/json' \
    -d '{"email":"nobody@example.org","password":"wrong"}'
done
# 10 × 401, затем 429 + Retry-After
```

Учтите: успешные входы тоже тратят квоту. После проверки подождите 5 минут
или перезапустите сервис (счётчики in-memory и сбрасываются).

---

## 13. Конструктор (статика)

Скопируйте статику на сервер (команда — на машине с исходниками):

```bash
rsync -a --delete HealthDiary_Constructor/ healthdiary@SERVER:/srv/healthdiary/constructor/
```

На сервере выставите права (nginx читает как `www-data`, запись не нужна):

```bash
sudo chown -R root:www-data /srv/healthdiary/constructor
sudo chmod -R a+rX /srv/healthdiary/constructor
```

nginx отдаёт её как обычные файлы по HTTPS (`location /` в блоке §10).
Сборки у конструктора нет: это HTML/CSS/JS как есть.

### Захардкоженный адрес API и как он решён

В `HealthDiary_Constructor/js/app-auth-and-roles.js` (строка ~1099) стоит:

```js
const HD_API_BASE = (window.HD_API_BASE || localStorage.getItem('hd_api_base') || 'http://127.0.0.1:8080').replace(/\/+$/, '');
```

В браузере пользователя `127.0.0.1:8080` означает «мой собственный компьютер»,
а не сервер, и по HTTPS браузер заблокирует запрос как mixed content.

**Решение от 02.11.2026 — same-origin (§10):** nginx отдаёт статику на `/` и
проксирует `/api/` на backend, поэтому в JS достаточно `const HD_API_BASE = '';`
(или не задавать переменную вовсе и поправить дефолт). Тогда CORS не нужен,
`APP_CORS_ORIGINS` пустой, а мобильное приложение и веб ходят на один адрес.

Правка самой строки в репозиторий **пока не внесена** (ждёт отдельного
решения, см. `docs/precloud-readiness.md`, P0-5). Пока строка не изменена,
конструктор на домене не сможет войти в серверный режим и будет работать в
локальном демо-режиме (localStorage): серверный API, CORS и лимиты от него не
зависят, но веб-клиент к ним не обращается.

Альтернатива на случай, если фронт и API разведут по разным именам: заменить
строку на `const HD_API_BASE = 'https://api.example.ru';` и вписать этот же
origin плюс адрес фронта в `APP_CORS_ORIGINS` (§11). Только тогда появляется
CORS.

---

## 14. Мобильное приложение

### Сборка release

Локально (JDK 21 для Android-сборки, `GRADLE_USER_HOME` — свой):

```powershell
$env:JAVA_HOME = 'C:\Users\Паша\.jdks\jbr-21.0.11-1'
$env:GRADLE_USER_HOME = 'C:\gradle-home'
cd mobile-platform
.\gradlew.bat :app:assembleRelease --no-watch-fs -PreleaseApiBaseUrl=https://healthdiary-test.ru/
```

- `-PreleaseApiBaseUrl=...` задаёт `BuildConfig.API_BASE_URL` release-сборки;
  по умолчанию — `https://api.healthdiary.ru/`. При одном адресе на всё
  указывайте адрес стенда (`https://healthdiary-test.ru/`).
- Без `signingConfig` получается **unsigned** APK:
  `app/build/outputs/apk/release/app-release-unsigned.apk`. Установить его на
  устройство нельзя, пока не подпишете.
- Debug-адрес (`-PapiBaseUrl`) на release не влияет.
- Release использует `res/xml/network_security_config.xml`: базовое правило —
  `cleartextTrafficPermitted="false"`, поэтому боевой домен только HTTPS.
  Исключения для `10.0.2.2`, `localhost` и `127.0.0.1` остались в основном
  конфиге для локальной отладки (это не боевые адреса), а debug-набор
  ресурсов дополнительно разрешает любой cleartext. `http://`-адрес боевого
  домена в release приведёт к сетевой ошибке — это ожидаемо и правильно.

### Ключ и подпись (не коммитить)

```powershell
keytool -genkeypair -v -keystore healthdiary-release.jks `
  -alias healthdiary -keyalg RSA -keysize 2048 -validity 10000
```

Храните `.jks` и пароли **вне репозитория** (например,
`C:\Users\<you>\.healthdiary\`), сделайте резервную копию: потеря ключа =
невозможность обновить приложение в Google Play/на устройствах.

Подключение подписи в `mobile-platform/app/build.gradle.kts` (добавить
самостоятельно; в репозитории подписи нет намеренно):

```kotlin
import java.util.Properties

val keystoreProps = Properties().apply {
    val f = rootProject.file("../keystore.properties")   // файл вне git
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    signingConfigs {
        create("release") {
            if (keystoreProps.isNotEmpty()) {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        release {
            if (keystoreProps.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}
```

`keystore.properties`:

```properties
storeFile=/absolute/path/healthdiary-release.jks
storePassword=...
keyAlias=healthdiary
keyPassword=...
```

Альтернатива без файла — читать те же значения из переменных окружения
(`System.getenv("HD_KEYSTORE_FILE")` и т. п.) в CI. В `.gitignore` добавьте
`keystore.properties` и `*.jks` (в текущем репозитории этих правил нет —
проверьте перед коммитом).

### Проверка APK

```powershell
# подпись
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\<версия>\apksigner.bat" verify --print-certs `
  app\build\outputs\apk\release\app-release.apk

# адрес API в BuildConfig (release)
Get-Content app\build\generated\source\buildConfig\release\com\example\healthdiary\BuildConfig.java |
  Select-String API_BASE_URL
```

На устройстве после установки проверьте вход на боевом аккаунте и что
приложение не пытается открыть `http://`: в release-конфиге cleartext
запрещён, поэтому такая попытка сразу даст ошибку сети.

---

## 15. Бэкапы

### Windows: `db/backup-encrypted.ps1`

```powershell
$env:BACKUP_KEY = '<base64 32 байта>'   # хранить ОТДЕЛЬНО от бэкапов
.\db\backup-encrypted.ps1 -Output D:\healthdiary-backups -Database DB -KeepDays 30
```

Для боевой базы укажите её имя: `-Database healthdiary -HostName 127.0.0.1 -UserName healthdiary`.

Формат `.hdbackup`: `HDBAK1 | IV | HMAC-SHA256 | AES-256-CBC ciphertext`.
Ключ не хранится рядом с бэкапом: при утере ключа бэкап не восстановить.

Восстановление (проверьте на **пустой** базе):

```powershell
$env:BACKUP_KEY = '<тот же ключ>'
.\db\backup-encrypted.ps1 -Decrypt D:\healthdiary-backups\healthdiary_20261024_120000.hdbackup -OutFile restore.sql
& 'C:\Program Files\PostgreSQL\18\bin\psql.exe' -U postgres -d healthdiary_restore -v ON_ERROR_STOP=1 -f restore.sql
```

### Linux: аналог для cron

`/usr/local/sbin/healthdiary-backup.sh` (root, `chmod 700`):

```bash
#!/usr/bin/env bash
set -euo pipefail
umask 077

STAMP=$(date +%Y%m%d_%H%M%S)
DIR=/var/backups/healthdiary
KEY_FILE=/etc/healthdiary/backup.pass    # отдельно от бэкапов, chmod 600
OUT="$DIR/healthdiary_$STAMP.dump.enc"
mkdir -p "$DIR"
trap 'rm -f "$OUT.tmp"' EXIT

pg_dump -h 127.0.0.1 -U healthdiary -d healthdiary \
  --no-owner --no-privileges -Fc \
  | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt \
      -pass "file:$KEY_FILE" \
      -out "$OUT.tmp"

mv "$OUT.tmp" "$OUT"
sha256sum "$OUT" > "$OUT.sha256"
find "$DIR" -name 'healthdiary_*' -mtime +30 -delete
```

Пароль для `backup.pass` — длинная случайная строка
(`openssl rand -base64 48`), хранится в менеджере секретов и на бумаге в
сейфе, **не** на том же диске, что бэкапы. `sha256` — контроль целостности,
не защита от подмены. `trap` удаляет недописанный `.tmp`, если `pg_dump`
упал: неполный дамп не должен выглядеть как готовый бэкап.

cron (запуск от root, лог — в journal или файл):

```cron
15 2 * * * /usr/local/sbin/healthdiary-backup.sh >> /var/log/healthdiary-backup.log 2>&1
```

Восстановление (сначала создайте пустую БД):

```bash
sudo -u postgres createdb -O healthdiary healthdiary_restore
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass file:/etc/healthdiary/backup.pass \
  -in /var/backups/healthdiary/healthdiary_YYYYMMDD_HHMMSS.dump.enc \
  | pg_restore -h 127.0.0.1 -U healthdiary -d healthdiary_restore --no-owner --no-privileges
```

Проверка восстановления — регулярно, не только «файл создался»:

```bash
psql -h 127.0.0.1 -U healthdiary -d healthdiary_restore \
  -c 'select count(*) from users.accounts;'
# число должно совпасть с боевым (или быть близким к нему)
```

Для медицинских данных бэкап — это персональные данные: шифруйте, ограничьте
доступ, храните не на том же сервере, где работает база.

---

## 16. Обновления и откат

Порядок на каждое обновление:

1. **Бэкап** базы и текущего jar:
   ```bash
   sudo -u healthdiary mkdir -p /opt/healthdiary/backups
   sudo -u healthdiary cp /opt/healthdiary/repo/backend-platform/build/libs/backend-platform-1.0-SNAPSHOT.jar \
     /opt/healthdiary/backups/backend-$(date +%Y%m%d_%H%M%S).jar
   ```
2. **Новые миграции** (только те, которых ещё нет): по номерам,
   `psql -v ON_ERROR_STOP=1 -f ...`. Миграции не идемпотентны по смыслу —
   не применяйте одну и ту же дважды. Снимок `db/schema_current.sql` для
   обновления **не** используется (это путь пустой базы, `db/bootstrap.sh`):
   после новых миграций его пересобирают из работающей базы.
3. **Сборка**: `./gradlew bootJar --no-watch-fs`.
4. **Рестарт**:
   ```bash
   sudo systemctl restart healthdiary
   sudo systemctl status healthdiary --no-pager
   sudo journalctl -u healthdiary -n 50 --no-pager
   ```
5. **Проверка** (раздел 17).
6. **Конструктор** (если менялся): `rsync` статики, браузерный hard-reload.

Откат:

- приложение: остановить, вернуть предыдущий jar, `systemctl start`;
- база: если миграция меняла данные (`22_hashed_sessions` удаляет сессии) —
  восстановить бэкап из шага 1; миграции «назад» не пишутся;
- после отката проверьте вход и `/v3/api-docs` (должен быть `401`).

---

## 17. Проверки после запуска

```bash
BASE=https://healthdiary-test.ru

# 1. TLS и HSTS
curl -sSI $BASE/api/surveys | grep -iE 'HTTP/|strict-transport-security'

# 2. Swagger выключен: 401, не 200 и не 404
curl -s -o /dev/null -w '%{http_code}\n' $BASE/v3/api-docs          # 401
curl -s -o /dev/null -w '%{http_code}\n' $BASE/swagger-ui/index.html # 401

# 3. Вход: 200 с верным паролем, 401 с неверным.
# Замените на свой боевой аккаунт: демо-аккаунтов в проде быть не должно.
curl -s -o /dev/null -w '%{http_code}\n' -X POST $BASE/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"user@example.org","password":"<пароль>"}'          # 200
curl -s -o /dev/null -w '%{http_code}\n' -X POST $BASE/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"user@example.org","password":"wrong"}'             # 401

# 4. Статика на том же адресе (одно имя на всё)
curl -s -o /dev/null -w '%{http_code}\n' $BASE/                    # 200, index.html
curl -s $BASE/ | grep -c 'js/app-'                                  # > 0

# 5. Порт 8080 не слушает наружу
ss -ltnp | grep 8080     # только 127.0.0.1

# 6. Ключи в git отсутствуют (docs/README содержат только плейсхолдеры)
cd /opt/healthdiary/repo
git ls-files | grep -E '(^|/)\.env$' && echo 'ВНИМАНИЕ: .env в git' || echo '.env в git нет'
git grep -nE '^(APP_CRYPTO_KEY|APP_CRYPTO_EMAIL_HASH_KEY|GIGACHAT_AUTH_KEY)=.+' \
  -- ':!*.md' ':!*.example' || echo 'секретов в git нет'
```

`/api/auth/login` в health-check означает именно проверку входа (200/401):
это публичный POST (как и `/api/auth/register`), который не требует токена.
`GET` на этот путь смысла не имеет (405).

---

## 18. Чек-лист

### Перед запуском

- [ ] A-запись домена (одна, `@`) резолвится на VPS (`dig +short`).
- [ ] Firewall: 22/80/443 открыты, 8080 закрыт; backend слушает
      `127.0.0.1` (`SERVER_ADDRESS`).
- [ ] `APP_CRYPTO_KEY` и `APP_CRYPTO_EMAIL_HASH_KEY` сгенерированы,
      **разные**, лежат в `/etc/healthdiary/backend.env` с правами `600`.
- [ ] `APP_CRYPTO_EMAIL_HASH_KEY` зафиксирован: при переносе данных он
      совпадает с ключом существующих `email_hash`; для новой базы задан
      один раз и не меняется.
- [ ] `GIGACHAT_AUTH_KEY` задан (или сознательно пуст — Советчик отдаёт 503).
- [ ] База создана и рабочая: **пустая** — `DB_USER=healthdiary
      ./db/bootstrap.sh -d healthdiary` (снимок схемы + справочники, нужен
      клиент psql 13+), **уже работающая** — миграции `16`–`26` по порядку;
      `zz_verify.sql` чистый.
- [ ] Справочники заполнены: после bootstrap —
      `select count(*) from surveys.access_levels` = 8 (2 действующих + 6 legacy) и 85 строк в 15 словарях;
      на существующей базе они уже есть (раздел 6).
- [ ] Модели не нужны: `models/` и `model_fp32.onnx.data` на сервер **не**
      переносятся (RAG отключён); `media/` существует и доступен на запись.
- [ ] `bootJar` собран JDK 23; юнит-тесты `unitTest` зелёные.
- [ ] systemd-юнит включён (`systemctl enable`), `EnvironmentFile` и
      `WorkingDirectory` верные.
- [ ] nginx получил сертификат через `certbot`, HSTS в заголовках.
- [ ] `APP_CORS_ORIGINS` пустой (один origin — CORS не нужен).
- [ ] `TRUST_FORWARDED_FOR=true` **только** при прокси, который
      перезаписывает `X-Forwarded-For`.
- [ ] Конструктор выложен в `/srv/healthdiary/constructor`, nginx отдаёт его
      на `/`; адрес API в `app-auth-and-roles.js` поправлен на same-origin
      (иначе конструктор работает в демо-режиме).
- [ ] Release APK собран с `-PreleaseApiBaseUrl` и подписан; cleartext
      запрещён; `BuildConfig.API_BASE_URL` — HTTPS.
- [ ] Бэкап настроен (cron), ключ хранится отдельно, восстановление
      проверено на пустой базе.
- [ ] Секретов нет в git (`git grep`), `.env` не попал в коммит.

### После запуска

- [ ] `https://healthdiary-test.ru/api/surveys` без токена → `401`.
- [ ] `/v3/api-docs` и `/swagger-ui/index.html` → `401`.
- [ ] Вход своего аккаунта → `200`; неверный пароль → `401`.
- [ ] Статика открывается на том же адресе (`/` → `200`, `index.html`).
- [ ] Rate limit: 11-я попытка входа → `429` + `Retry-After`; при этом
      разные клиенты за прокси не делят одну квоту.
- [ ] `journalctl -u healthdiary` без ошибок; `emailHash=separate`.
- [ ] Мобильное приложение входит на боевой аккаунт по HTTPS.
- [ ] Бэкап за ночь создан и расшифровывается; восстановление в scratch-БД
      даёт те же счётчики.

---

## 19. Что остаётся за рамками и известно

- **Домен и сертификат.** `healthdiary-test.ru` — рабочий плейсхолдер: домен
  ещё не куплен, DNS-записей нет. До покупки домена стенд поднять нельзя
  (release-сборка мобильного запрещает cleartext, IP-адрес не подходит).
  См. `docs/precloud-readiness.md`, P0-7.
- **Подпись APK.** В репозитории `signingConfig` нет — `assembleRelease`
  даёт unsigned APK. Keystore создаёт владелец, хранит вне git.
- **Конструктор и `HD_API_BASE`.** Дефолт `http://127.0.0.1:8080` не менялся
  этой задачей (P0-5 в `docs/precloud-readiness.md`). При схеме «один адрес»
  правка сводится к `const HD_API_BASE = '';`, при разведении на два имени —
  к абсолютному HTTPS-адресу API плюс `APP_CORS_ORIGINS`. Без этого серверный
  режим конструктора на домене не заработает — это известное ограничение, а
  не регрессия развёртывания.
- **Rate limit in-memory.** Счётчики живут в процессе: перезапуск их
  сбрасывает, несколько инстансов backend имеют каждый свой лимит. Для одного
  VPS этого достаточно; общий стор (Redis/таблица) — отдельная задача.
- **Медиа без токена.** `GET /api/media/{id}` публичен (аудит F-40): картинки
  вопросов доступны по случайному UUID без авторизации. Это осознанно для
  загрузчика мобильного клиента, но не «исправлено» развёртыванием.
- **Dev-профиль.** `application-dev.properties` по-прежнему подключает
  `backend-platform/.env` и отключает проверку TLS GigaChat. В проде профиль
  `prod` этот файл не читает (проверено: без env приложение падает на
  `APP_CRYPTO_KEY`, а не берёт ключ из `.env`).
- **GigaChat TLS.** В проде `gigachat.verify-ssl-certs=true`. Если sandbox
  GigaChat подписан CA, которого нет в JDK, импортируйте CA в truststore JVM
  (`keytool -importcert`), а не отключайте проверку.
