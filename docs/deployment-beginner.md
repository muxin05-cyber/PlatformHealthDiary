# Развёртывание HealthDiary на сервере — пошагово для новичка

Это инструкция «с нуля»: вы никогда не разворачивали сайты, у вас есть Windows-компьютер,
VPS с Ubuntu и желание поднять HealthDiary по HTTPS. Все шаги объясняют **что**, **зачем** и
**как проверить**. Технические детали и альтернативы — в `docs/deployment.md`; здесь —
понятный маршрут.

Что получится в конце:

```
Браузер/телефон ──HTTPS──► nginx (домен.ru)
                              ├── /        → статика конструктора (HTML/CSS/JS)
                              └── /api/     → backend 127.0.0.1:8080 ──TLS──► управляемая PostgreSQL у провайдера
```

Один домен на всё: и сайт, и API. Поэтому не нужен CORS, а в браузере не будет
«mixed content» (когда HTTPS-страница пытается обратиться к `http://`).

---

## 0.0. Словарь: что есть что (и чего НЕ нужно делать)

| Термин | Что это простыми словами | Где находится |
|---|---|---|
| **Ваш компьютер** | Windows-ноутбук, с которого вы работаете | у вас на столе |
| **Виртуалка / VPS / сервер** | Чужой компьютер, который вы арендуете в облаке. На нём будут жить сайт и backend | в дата-центре провайдера |
| **Ubuntu** | Бесплатная операционная система, как Windows, только для серверов. **Ставится на арендованный сервер, а не на ваш компьютер** | на виртуалке |
| **Терминал / SSH** | Окно, в котором вы «заходите» на сервер и пишете команды | PowerShell на Windows или веб-консоль в панели облака |
| **nginx** | Программа на сервере, которая встречает посетителей и отдаёт им сайт, а запросы к API передаёт backend | на виртуалке |
| **PostgreSQL (managed)** | База данных — сервис, который вы заказываете в панели облака | на серверах провайдера |
| **Домен** | Имя сайта, например `healthdiary-test.ru` | покупается у регистратора |
| **DNS / A-запись** | Настройка, которая говорит «это имя → вот этот IP» | у регистратора или в облаке |
| **TLS / HTTPS** | Шифрование в браузере (зелёный замок), сертификат бесплатный от Let's Encrypt | настраивается на сервере |
| **systemd** | «Диспетчер программ» Linux: следит, чтобы backend работал и перезапускался | на виртуалке |

**Главное, что нужно понять:** Ubuntu нужна **на сервере, который вы арендуете**. На вашем
Windows-ноутбуке ничего переустанавливать не нужно. Вы просто открываете терминал и
подключаетесь к серверу — как к удалённому компьютеру.

---

## 0. Что нужно до начала (купить/завести)

| Что | Зачем | Пример |
|---|---|---|
| VPS с Ubuntu 24.04, 2 vCPU / 4 ГБ RAM | Там будет жить backend, БД и nginx | российский провайдер (требование заказчика) |
| Домен (например `healthdiary-test.ru`) | HTTPS-сертификат выдаётся только на имя, не на IP; мобильное приложение запрещает http | покупка у регистратора |
| Доступ к DNS домена | Направить имя на сервер (A-запись) | панель регистратора |
| SSH-доступ (root или sudo-пользователь) | Управлять сервером | `ssh root@IP` |
| Исходники проекта (этот репозиторий) | Собрать backend и выложить статику | локально / приватный git |

Проверка: `ping домен.ru` должен показать IP вашего VPS (после настройки DNS; может
занять от минуты до пары часов).

---

## 0.1. Какое облако выбрать в России

Разворачиваемся **в российском облаке**, а не в зарубежном. Причины простые:

- **Данные в России (152-ФЗ).** В проекте медицинские данные, а закон требует хранить
  персональные данные россиян на серверах в РФ. Российские провайдеры это обеспечивают и
  заявляют соответствие 152-ФЗ (у части — до УЗ-1).
- **Оплата.** Зарубежные облака (AWS, Google Cloud, Azure, DigitalOcean, Hetzner) из России
  оплатить российской картой нельзя, а аккаунты могут блокироваться по санкционным причинам.
- **Доступность.** Российские сервисы (DNS, S3-хранилище, поддержка) работают без
  «зарубежных прослоек», которые иногда ограничивают доступ из РФ.

### Сравнение (конфигурация 2 vCPU / 4 ГБ RAM / 40 ГБ NVMe + IPv4, Москва, 2026)

| Провайдер | Цена/мес | Трафик | Управляемая PostgreSQL | Заметка |
|---|---|---|---|---|
| **immers.cloud** | ≈ 1 994 ₽ | без тарификации | нет | самый дешёвый, только Москва, выделенные ядра |
| **Cloud.ru** | ≈ 2 745 ₽ | исходящий платный | да | доля vCPU 10/30/100 %, 9 ЦОД в РФ |
| **Timeweb Cloud** | ≈ 3 000 ₽ | безлимит | да | фиксированные тарифы, простая панель, 152-ФЗ |
| **Selectel** | ≈ 3 231 ₽ | 3 ТБ, далее 0,9 ₽/ГБ | да | 152-ФЗ до УЗ-1, аттестованные сегменты |
| **Yandex Cloud** | ≈ 3 450 ₽ | 100 ГБ бесплатно | да | экосистема сервисов, 152-ФЗ УЗ-1 |

Источник цифр — сравнение на одинаковой конфигурации:
[tproger.ru, «Облачные серверы в России 2026»](https://tproger.ru/articles/oblachnye-servery-v-rossii-sravnivaem-provajderov-na-odinakovoj).
Цены меняются; проверяйте конфигуратор перед покупкой.

**Ориентир по бюджету на месяц:** виртуалка 2 000–3 500 ₽ + публичный IP 100–200 ₽
(иногда входит в тариф) + S3 для бэкапов 50–200 ₽ + домен 300–1 000 ₽ **в год**.
Управляемая PostgreSQL добавляет ещё ~1 500–3 000 ₽/мес — на тестовом стенде можно
обойтись своей базой на виртуалке.

### Что рекомендую именно для HealthDiary

Вы выбрали **управляемую PostgreSQL** — это снимает с вас бэкапы, обновления и
перезапуск базы. Тогда:

1. **Timeweb Cloud — оптимально.** Виртуалка + управляемая PostgreSQL в одном аккаунте,
   безлимитный трафик, простая панель, оплата российской картой. Виртуалка 2 vCPU / 4 ГБ /
   50 ГБ NVMe + managed PostgreSQL в Москве.
2. **Yandex Cloud** — если нужен managed PostgreSQL с мониторингом и бэкапами и вы готовы
   разобраться с IAM (дороже).
3. **Selectel** — если требования 152-ФЗ/госсектор жёсткие.

Проверьте у выбранного провайдера: **PostgreSQL 16+**, **TLS обязателен**, **автобэкапы**,
регион **Москва**.

> **Своя БД на виртуалке** остаётся запасным вариантом, если захотите сэкономить (шаг 4.3):
> бесплатно, но бэкапы и обновления PostgreSQL — на вас.

### Чем варианты отличаются на практике (и где будут сложности)

| Вариант | Сильная сторона | Главные сложности именно у вас |
|---|---|---|
| **Timeweb Cloud** | Фикс-цена, безлимитный трафик, простая панель, управляемая PostgreSQL | Публичный IPv4 платный; управляемая БД дороже виртуалки; бэкапы считаются по объёму диска; поддержка — чат/тикеты |
| **Yandex Cloud** | Managed PostgreSQL + Object Storage + мониторинг в одном аккаунте, 152-ФЗ УЗ-1 | Самая сложная консоль: cloud → folder → service accounts → IAM; цена складывается из десятка строк (vCPU, RAM, диск, IP, трафик); квоты новому аккаунту; базовый тариф поддержки — до 24 ч на тикет |
| **Selectel** | 152-ФЗ до УЗ-1, аттестованные сегменты, 3 ТБ трафика | Нет тестового периода, минимальное пополнение; выключенная ВМ всё равно платится полностью; «инженерная» консоль (пулы `ru-7a`, приватные сети) — новичку тяжелее; бэкапы за ГБ |
| **immers.cloud** | Дешевле всех, выделенные ядра, до 30 дней теста, трафик свободный | Только Москва; **нет управляемой БД** — PostgreSQL ставите и обслуживаете сами; панель OpenStack, root через sudo, нет ISPmanager |
| **Cloud.ru** | Платите за долю vCPU (10/30/100 %), 9 ЦОД | Исходящий трафик платный (~3,7 ₽/ГБ) — при активных пользователях это ощутимо; доля 10 % = медленный сервер; менее «попсовая» консоль |
| **Своя БД на виртуалке** | Бесплатно, полный контроль, один сервер | Всё администрирование на вас: обновления PostgreSQL, бэкапы, восстановление, настройка памяти, мониторинг; при падении виртуалки падает и БД |
| **Управляемая БД** | Бэкапы, патчи, перезапуск при падении — за вас | Дороже; меньше контроля (версия, расширения, лимиты подключений); сеть и `sslmode=require`; привязка к провайдеру |

Практический вывод: **новичку проще всего Timeweb Cloud** (или immers.cloud, если готовы
сами администрировать PostgreSQL); **Yandex Cloud** — если хочется управляемую БД и вы
готовы разобраться с IAM; **Selectel** — если требования по 152-ФЗ жёсткие.

### Что заказать в облаке (для любого провайдера)

- Регион: **Россия, Москва** (ближе к пользователям и требованиям 152-ФЗ).
- Конфигурация: **2 vCPU, 4 ГБ RAM, 40–50 ГБ NVMe**.
- ОС: **Ubuntu 24.04 LTS**.
- **Публичный IPv4** (в некоторых облаках платный, 100–200 ₽/мес — это нормально).
- **SSH-ключ**, а не пароль: в панели облака добавьте свой публичный ключ (`ssh-keygen`
  на Windows создаёт `C:\Users\<вы>\.ssh\id_ed25519.pub`). Провайдеры часто вообще
  отключают вход по паролю.
- **Сетевой firewall (security group):** открыть 22 (SSH), 80 (HTTP), 443 (HTTPS).
  Порт 8080 — **не открывать**.

### Если у виртуалки только 2 ГБ RAM

Минимум для тестового стенда — **2 ГБ**, но это тесно: сборка `bootJar` на сервере
(Gradle + Java) может не влезть в память и упасть по OOM. Два выхода:

1. **Взять 4 ГБ** (обычно +500–800 ₽/мес) — самый простой путь.
2. **Оставить 2 ГБ и добавить swap** (файл подкачки на диске), тогда сборка пройдёт
   медленнее, но не упадёт:

   ```bash
   fallocate -l 4G /swapfile
   chmod 600 /swapfile
   mkswap /swapfile
   swapon /swapfile
   echo '/swapfile none swap sw 0 0' >> /etc/fstab
   free -h   # должно появиться Swap: 4.0Gi
   ```

   Либо **собирать jar на своём компьютере** (там JDK 23 уже стоит) и копировать на
   сервер — тогда память сервера для сборки не нужна (см. шаг 6.1).

30 ГБ диска для тестового стенда достаточно: jar ~80 МБ, статика ~15 МБ, система ~5 ГБ,
бэкапы тестовой базы — единицы мегабайт.

### При создании виртуалки в панели: что заполнять

| Поле | Что делать | Почему |
|---|---|---|
| **Имя сервера** | можно оставить сгенерированное или назвать `healthdiary-test` | это подпись и hostname, на работу не влияет |
| **Комментарий** | необязательно: «HealthDiary тестовый стенд» | только для вас |
| **Проект** | оставьте «Общий проект» (или создайте свой) | это папка для группировки ресурсов в панели |
| **Cloud-init** | **пропустить** (оставить пустым) | скрипт выполнится один раз при загрузке без наглядного вывода; то же самое сделаем вручную по шагам и увидим результат |
| **Авторизация** | пароль (сохраните сгенерированный) или SSH-ключ | пароль проще; после входа можно сменить |
| **Регион** | Москва | 152-ФЗ и задержка |

Если всё же хотите, чтобы swap создался автоматически ещё до вашего входа, можно вписать
в Cloud-init:

```yaml
#cloud-config
package_update: true
swap:
  filename: /swapfile
  size: 4G
  maxsize: 4G
```

Но проще добавить swap вручную после подключения (см. выше) — там видно результат.

### Домен, DNS и сертификат

- Домен покупается у российского регистратора (reg.ru, RU-Center) — российская карта,
  договор, поддержка.
- DNS: проще всего DNS регистратора или DNS облака (Timeweb/Yandex/Selectel). Создайте
  **одну A-запись** `@` → IP вашей виртуалки. Cloudflare и подобные зарубежные DNS-прокси
  не нужны и могут мешать.
- Сертификат HTTPS: **Let's Encrypt** работает из России без ограничений, `certbot` есть
  в репозиториях Ubuntu (шаг 8). Платный сертификат не нужен.

### Бэкапы «наружу»

Держать дампы только на той же виртуалке опасно (умрёт диск — умрут и данные). У всех
российских облаков есть **S3-совместимое хранилище** (Timeweb S3, Yandex Object Storage,
Selectel S3) — туда складывайте дампы через `rclone` (шаг 10).

### Чего избегать

- AWS / Google Cloud / Azure / DigitalOcean / Hetzner — оплата и доступ из РФ.
- Cloudflare как DNS/прокси — зарубежный сервис, может ограничивать доступ.
- «Дешёвые» зарубежные VPS с оплатой криптой — данные вне РФ, риск блокировки.

---

## 1. Первое подключение к серверу

**Что происходит:** вы арендовали виртуалку — это удалённый компьютер, на котором уже
установлена Ubuntu (вы выбрали её при заказе в панели облака). **У себя на Windows ничего
ставить и переустанавливать не нужно.** Вы просто подключаетесь к этому удалённому
компьютеру.

**Два способа получить терминал:**

1. **Веб-консоль в панели облака (проще всего).** У Timeweb/Yandex/Selectel/immers в
   карточке виртуалки есть кнопка «Консоль» / «VNC» / «Терминал» — открывается чёрное окно
   с командной строкой в браузере. Ничего устанавливать не надо.
2. **PowerShell на Windows.** В Windows 10/11 уже есть клиент SSH — откройте PowerShell
   (пуск → «PowerShell») и подключитесь:

```powershell
ssh root@ВАШ_IP
```

Первый раз спросит «подтвердить отпечаток» — пишете `yes`, затем пароль
(если пароль включён). В облаках чаще вход **по SSH-ключу**:

```powershell
ssh -i $env:USERPROFILE\.ssh\id_ed25519 root@ВАШ_IP
```

Точную команду подключения обычно показывает панель облака (кнопка «Подключиться»).
Пользователь может быть не `root`, а `ubuntu` — смотрите в панели.

### Первый вход в веб-консоль: что писать в «login» и «password»

Веб-консоль спрашивает два поля:

- `login:` — введите `root` (или пользователя, которого указала панель, например `ubuntu`).
- `password:` — **вставьте сгенерированный пароль из панели сервера** (обычно вкладка
  «Информация» / «Доступ», поле «Пароль root»). Если пароль скрыт «глазом» — откройте.

Особенности, которые пугают новичков:

- **При вводе пароля на экране ничего не появляется** (ни звёздочек, ни точек) — это
  нормально, так устроены терминалы. Просто вставьте и нажмите Enter.
- В веб-консоли вставка — правой кнопкой мыши («Paste») или `Ctrl+Shift+V`; в PowerShell —
  правой кнопкой или `Ctrl+Shift+V` (обычный `Ctrl+V` может не сработать).
- Если пишет `Access denied` — пароль скопирован с лишним пробелом/переносом или неверный:
  сбросьте пароль в панели («Сбросить пароль» / «Изменить») и попробуйте снова.
- После успешного входа приглашение станет вида `root@healthdiary:~#` — вы внутри.

> **Важно понимать:** после подключения все команды из этой инструкции (`apt`, `psql`,
> `systemctl`, `cd /opt/...`) выполняются **на сервере**, а не на вашем компьютере. Строка
> приглашения в терминале будет выглядеть примерно так: `root@healthdiary:~#`. Если вы
> видите `C:\Users\...>` — это PowerShell на Windows, а не сервер: сначала выполните `ssh`.

**Что сделать сразу после входа:**

```bash
# обновить пакеты — на свежем сервере часто дыры в старых версиях
apt update && apt upgrade -y

# поставить базовые утилиты
apt install -y curl git unzip nano ufw
```

**Проверка:** `date` показывает время, `apt` работает без ошибок.

---

## 2. Отдельный пользователь и каталоги

**Зачем:** не запускать приложение от `root`. Если в нём найдут дыру, вреда меньше.
Каталоги: `/opt/healthdiary` — код и сборка, `/etc/healthdiary` — секреты,
`/srv/healthdiary/constructor` — сайт.

```bash
adduser --system --group --home /opt/healthdiary --shell /usr/sbin/nologin healthdiary
mkdir -p /opt/healthdiary /etc/healthdiary /srv/healthdiary/constructor
chown -R healthdiary:healthdiary /opt/healthdiary
```

Клонируем репозиторий (нужен доступ к приватному git — deploy-ключ или пароль):

```bash
sudo -u healthdiary git clone <URL-репозитория> /opt/healthdiary/repo
```

**Проверка:** `ls /opt/healthdiary/repo` — видите `backend-platform`, `HealthDiary_Constructor`, `db`.

> Почему репозиторий на сервере, а не «залили папку»: так обновления делаются одной
> командой `git pull`, и не нужно вручную копировать десятки файлов.

**Если git-хостинга нет — это не блокер.** Код можно загрузить архивом:

1. На своём компьютере соберите zip с папками `backend-platform` (вместе с уже собранным
   `build/libs/*.jar`), `HealthDiary_Constructor`, `db`.
2. Загрузите его через WinSCP (SFTP) в `/opt/healthdiary/` и распакуйте:

   ```bash
   apt install -y unzip
   cd /opt/healthdiary
   unzip healthdiary-deploy.zip -d repo
   chown -R healthdiary:healthdiary /opt/healthdiary/repo
   ```

3. При обновлениях просто загружайте новый архив и пересобирайте jar (или копируйте новый
   jar) — `git pull` будет недоступен, но работать всё будет.

Git-хостинг (GitVerse, GitFlic, GitHub) удобнее для регулярных обновлений и нескольких
разработчиков. Для первого запуска достаточно архива.

### Если выбран GitHub: залить код и склонировать на сервер

**На своём компьютере (PowerShell):**

1. Создайте на GitHub **приватный** репозиторий `healthdiary` (без README и .gitignore —
   чтобы не было конфликтов при первом push).
2. Создайте токен: GitHub → Settings → Developer settings → Personal access tokens →
   Tokens (classic) → Generate new token → галочка `repo` → скопируйте токен.
3. В папке проекта:

   ```powershell
   cd "C:\Users\Паша\Documents\Programming HealthDiary"
   git remote add origin https://github.com/ВАШ_ЛОГИН/healthdiary.git
   git push -u origin master
   ```

   Когда спросит логин/пароль: логин — ваш логин GitHub, пароль — **токен** (не пароль
   аккаунта). Заливается ~70–100 МБ, это может занять несколько минут.

**На сервере — доступ только на чтение (deploy key):**

```bash
apt install -y git
mkdir -p /opt/healthdiary/.ssh
chown healthdiary:healthdiary /opt/healthdiary/.ssh
chmod 700 /opt/healthdiary/.ssh
sudo -u healthdiary ssh-keygen -t ed25519 -N "" -f /opt/healthdiary/.ssh/healthdiary_deploy -C "healthdiary server"
cat /opt/healthdiary/.ssh/healthdiary_deploy.pub
```

Скопируйте вывод (публичный ключ) → GitHub → ваш репозиторий → Settings → Deploy keys →
Add deploy key → вставьте ключ, «Allow write access» **не** включайте → Add key.

```bash
cat > /opt/healthdiary/.ssh/config <<'EOF'
Host github.com
  IdentityFile /opt/healthdiary/.ssh/healthdiary_deploy
  IdentitiesOnly yes
EOF
chown healthdiary:healthdiary /opt/healthdiary/.ssh/config
chmod 600 /opt/healthdiary/.ssh/config

sudo -u healthdiary git clone git@github.com:ВАШ_ЛОГИН/healthdiary.git /opt/healthdiary/repo
sudo -u healthdiary git -C /opt/healthdiary/repo log --oneline -1
```

Первый раз SSH спросит отпечаток ключа github.com:

```
The authenticity of host 'github.com (140.82.121.3)' can't be established.
ED25519 key fingerprint is SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU.
Are you sure you want to continue connecting (yes/no/[fingerprint])?
```

Это **нормально**: сервер впервые видит GitHub. Отпечаток `SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU` —
официальный ключ GitHub, можно писать `yes` и Enter.

Проверка доступа (должно ответить «Hi …! You've successfully authenticated»):

```bash
sudo -u healthdiary ssh -T git@github.com
```

Если после `yes` пишет `Repository not found` — в URL остался плейсхолдер `ВАШ_ЛОГИН`;
замените на свой логин GitHub. Если `Permission denied (publickey)` — deploy key не
добавлен или выбран не тот ключ (проверьте `/opt/healthdiary/.ssh/config`).

Обновления потом — одной командой:

```bash
sudo -u healthdiary git -C /opt/healthdiary/repo pull
```

> Если GitHub из вашей сети недоступен — используйте GitVerse или GitFlic (российские
> аналоги) или вариант с архивом выше. На сам сервер это не влияет.

---

## 3. Установка ПО

**Зачем:** backend написан на Java 23 (Spring Boot), база — PostgreSQL, сайт отдаёт nginx,
сертификат — certbot.

### 3.1. JDK 23

```bash
cd /tmp
curl -fsSLO https://corretto.aws/downloads/latest/amazon-corretto-23-x64-linux-jdk.deb
apt install -y ./amazon-corretto-23-x64-linux-jdk.deb
/usr/lib/jvm/java-23-amazon-corretto/bin/java -version
```

**Проверка:** в выводе `openjdk version "23..."`.

> Почему `apt install ./файл.deb`, а не `dpkg -i`: apt сам подтянет зависимости
> (`java-common`). Если вы уже сделали `dpkg -i` и получили «dependency problems» —
> исправляется одной командой: `apt --fix-broken install -y`.

> Почему именно 23, а не 21: проект собран toolchain'ом 23, на 21 `bootJar` не собирается.

### 3.2. Клиент PostgreSQL (для управляемой базы)

Вы выбрали **управляемую базу** — сервер PostgreSQL на виртуалке не нужен. Нужен только
клиент `psql`, чтобы залить схему в базу провайдера:

```bash
apt install -y postgresql-client
psql --version
```

**Проверка:** `psql --version` (нужен 13+, лучше 16).

> Почему клиент всё равно нужен: схему (`schema_current.sql`) и справочники заливаем с
> виртуалки по сети в базу провайдера. Самой базы здесь нет.
>
> Если всё же решите поднять свою базу — `apt install -y postgresql postgresql-contrib`,
> и пройдите шаг 4 в варианте «своя».

### 3.3. nginx и certbot (пока не настраиваем, только ставим)

```bash
apt install -y nginx certbot python3-certbot-nginx
```

**Проверка:** `nginx -v`.

### 3.4. Firewall

**Зачем:** наружу должны торчать только SSH (22), HTTP (80) и HTTPS (443). Порт backend
8080 — **только внутри**, чтобы его не достучались напрямую.

```bash
ufw allow 22/tcp
ufw allow 80/tcp
ufw allow 443/tcp
ufw enable
ufw status
```

**Проверка:** `ufw status` — три правила `ALLOW`.

> Почему не открываем 8080: TLS и защита живут в nginx. Если открыть 8080 наружу, кто-то
> сможет ходить в API по `http://` в обход HTTPS и лимитов прокси.

> **В облаке есть два уровня firewall.** Кроме `ufw` внутри сервера, у провайдера есть
> «security group» / «облачный firewall» на уровне сети. Настройте и там: входящие 22, 80,
> 443 — разрешены, 8080 — запрещён. Если этого не сделать, `ufw` может быть ни при чём:
> трафик отрежет ещё до сервера.

---

## 4. База данных (управляемая у провайдера)

**Зачем:** база — отдельный управляемый сервис у провайдера. Нам нужно её создать,
получить адрес/логин/пароль и залить схему. Бэкапами, обновлениями и перезапуском
занимается провайдер — это и есть смысл managed-базы.

### 4.1. Создать базу в панели облака

В панели провайдера: раздел «Базы данных» → «PostgreSQL» → «Создать».

Выберите:
- версию **PostgreSQL 16+**;
- размер: самый маленький (1 vCPU / 2 ГБ / 10–20 ГБ) — для тестового стенда хватит;
- **тот же регион**, что у виртуалки (Москва) — меньше задержка и проще сеть;
- **TLS** (в панелях называется «обязательное SSL-подключение») — включить;
- **автоматические бэкапы** — включить (обычно включены по умолчанию).

После создания панель покажет **хост, порт, имя базы, пользователя и пароль**. Пример:

```
host: pg-12345678.c5...db.yandex.net   port: 6432
db:   healthdiary                      user: healthdiary
```

Сохраните их — понадобятся в этом шаге и в шаге 5.

**Сеть.** В настройках сети управляемой БД разрешите подключение **только с IP вашей
виртуалки** (или используйте приватную сеть, если виртуалка и БД у одного провайдера).
Не открывайте базу «всем».

**Проверка:**

```bash
PGPASSWORD='<пароль>' psql "host=<host> port=<port> user=<user> dbname=<db> sslmode=require" -c 'select 1;'
```

> Почему `sslmode=require`: управляемая PostgreSQL почти всегда требует TLS. Без этого
> драйвер ответит ошибкой SSL.

### 4.2. Залить схему и справочники

С виртуалки (там стоит клиент `psql` из шага 3.2):

```bash
cd /opt/healthdiary/repo
export PGPASSWORD='<пароль из панели>'
export PGSSLMODE=require
DB_USER=<user> ./db/bootstrap.sh -h <host> -p <port> -d <db>
```

Скрипт применит `schema_current.sql`, заполнит справочники и проверит объекты.

**Если скрипт падает на «нет доступа к базе postgres»** (некоторые провайдеры запрещают
служебную базу), залейте схему вручную:

```bash
psql -h <host> -p <port> -U <user> -d <db> -v ON_ERROR_STOP=1 -f db/schema_current.sql
psql -h <host> -p <port> -U <user> -d <db> -v ON_ERROR_STOP=1 -f db/reference_data.sql
```

**Проверка:**

```bash
psql -h <host> -p <port> -U <user> -d <db> -c "select count(*) from surveys.access_levels;"  # 8
psql -h <host> -p <port> -U <user> -d <db> -f db/migrations/zz_verify.sql | grep -i fail    # пусто
```

### 4.3. Вариант «своя база» (если захотите сэкономить)

Если передумаете и решите не платить за managed-базу:

```bash
apt install -y postgresql postgresql-contrib
systemctl enable --now postgresql
sudo -u postgres psql -v ON_ERROR_STOP=1 <<'SQL'
CREATE ROLE healthdiary LOGIN PASSWORD 'ЗАМЕНИТЕ-НА-ДЛИННЫЙ-ПАРОЛЬ';
CREATE DATABASE healthdiary OWNER healthdiary ENCODING 'UTF8';
SQL
cd /opt/healthdiary/repo
export PGPASSWORD='<пароль>'
DB_USER=healthdiary ./db/bootstrap.sh -d healthdiary
```

Тогда в `backend.env` будет `SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/healthdiary`,
а бэкапы и обновления PostgreSQL — на вас (шаг 10).

> Почему «снимок», а не миграции 01–15: снимок — это полная готовая схема на сегодня
> (включая миграции 16–29). Миграции 01–15 — исторические патчи, на пустой базе они
> падают. Для **уже работающей** базы — наоборот: только новые миграции по номерам.

---

## 5. Секреты

**Зачем:** ключи шифрования и пароли нельзя хранить в коде/git. systemd прочитает их из
файла с правами `600` и передаст процессу — с диска их сможет прочитать только root.

### 5.1. Сгенерировать два разных ключа

```bash
openssl rand -base64 32   # это APP_CRYPTO_KEY
openssl rand -base64 32   # это APP_CRYPTO_EMAIL_HASH_KEY
```

- `APP_CRYPTO_KEY` — шифрует поля в БД (AES-256-GCM). Можно менять (есть ротация).
- `APP_CRYPTO_EMAIL_HASH_KEY` — считает `email_hash`, по которому ищется аккаунт при
  входе. **Задаётся один раз и не меняется**: смена = вход перестанет работать у всех.

> Почему они должны быть **разными**: если совпадают, ротация первого ключа сломает вход.

### 5.2. Создать файл

```bash
install -m 600 -o root -g root /dev/null /etc/healthdiary/backend.env
nano /etc/healthdiary/backend.env
```

Вставить (без кавычек, если в пароле нет спецсимволов):

```dotenv
APP_CRYPTO_KEY=<первый base64>
APP_CRYPTO_EMAIL_HASH_KEY=<второй base64>
GIGACHAT_AUTH_KEY=
SPRING_DATASOURCE_URL=jdbc:postgresql://<host из панели>:<port>/<db>?sslmode=require
DB_USER=<user из панели>
DB_PASSWORD=<пароль из панели>
APP_CORS_ORIGINS=
TRUST_FORWARDED_FOR=true
SERVER_ADDRESS=127.0.0.1
```

Пример для управляемой базы:

```dotenv
SPRING_DATASOURCE_URL=jdbc:postgresql://pg-12345678.c5.example.net:6432/healthdiary?sslmode=require
DB_USER=healthdiary
DB_PASSWORD=ДлинныйПарольИзПанели
```

Сохранить: `Ctrl+O`, `Enter`, `Ctrl+X`.

**Проверка:** `ls -l /etc/healthdiary/backend.env` → `-rw------- root root`.

> Почему `APP_CORS_ORIGINS` пустой: сайт и API на одном домене, браузер не делает
> cross-origin запросы, CORS не нужен. Пустое значение = «никаким чужим origin'ам нельзя».
>
> Почему `SERVER_ADDRESS=127.0.0.1`: backend не должен слушать внешний интерфейс, наружу
> его пускает только nginx.
>
> Почему `TRUST_FORWARDED_FOR=true`: за nginx лимит попыток входа должен считать реальный
> IP клиента. Работает только потому, что nginx **перезаписывает** этот заголовок (см. шаг 8).

---

## 6. Backend: сборка и запуск

### 6.1. Собрать исполняемый jar

```bash
cd /opt/healthdiary/repo/backend-platform
export JAVA_HOME=/usr/lib/jvm/java-23-amazon-corretto
./gradlew bootJar --no-watch-fs
ls -lh build/libs/backend-platform-1.0-SNAPSHOT.jar
```

**Проверка:** файл ~50–80 МБ.

> Первая сборка скачивает зависимости Gradle из интернета — это нормально и нужно один раз.
> В репозитории Gradle-обёртка закреплена на 8.14.3: на Gradle 9 `bootJar` ломается.

**Если у сервера 2 ГБ RAM и сборка падает** (`OutOfMemoryError`, `Killed`):

- соберите jar **на своём Windows-компьютере** (нужен JDK 23) и скопируйте на сервер:

  ```powershell
  # на Windows, в папке backend-platform
  $env:JAVA_HOME = 'C:\Users\<вы>\.jdks\corretto-23.0.2'
  .\gradlew.bat bootJar --no-watch-fs
  scp build\libs\backend-platform-1.0-SNAPSHOT.jar root@IP:/opt/healthdiary/repo/backend-platform/build/libs/
  ```

- или добавьте swap (см. раздел «Если у виртуалки только 2 ГБ RAM»).

Jar на 75 МБ; media/ и `.env` в него не входят — они лежат рядом на сервере.

### 6.2. Каталог для картинок

```bash
mkdir -p /opt/healthdiary/repo/backend-platform/media
chown -R healthdiary:healthdiary /opt/healthdiary/repo/backend-platform/media
```

**Зачем:** туда backend пишет картинки вопросов (`./media` относительно рабочего каталога).

### 6.3. systemd-юнит (сервис)

```bash
nano /etc/systemd/system/healthdiary.service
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
ExecStart=/usr/lib/jvm/java-23-amazon-corretto/bin/java -Xms256m -Xmx1024m -XX:MaxMetaspaceSize=384m -XX:+ExitOnOutOfMemoryError -jar /opt/healthdiary/repo/backend-platform/build/libs/backend-platform-1.0-SNAPSHOT.jar --spring.profiles.active=prod
Restart=on-failure
RestartSec=5
SuccessExitStatus=143
TimeoutStopSec=30
KillSignal=SIGTERM

MemoryMax=3400M
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
ReadWritePaths=/opt/healthdiary/repo/backend-platform/media

[Install]
WantedBy=multi-user.target
```

Запуск:

```bash
systemctl daemon-reload
systemctl enable --now healthdiary
systemctl status healthdiary --no-pager
journalctl -u healthdiary -n 100 --no-pager
```

**Проверка в логе:**

```
Схема БД проверена: ... миграций 16–29 на месте
Crypto keys: current=..., total=1, emailHash=separate
Tomcat started on port 8080
Started Main in ...
```

`emailHash=separate` — ключи разные, это правильно. Если `same-as-current` — ошибка
конфигурации.

> Почему systemd: сервис сам стартует после перезагрузки, сам перезапускается при падении
> (`Restart=on-failure`), а логи собираются в journalctl.
>
> Почему `SchemaVerifier`: приложение при старте проверяет, что схема полная (таблицы, вьюха
> карточек, колонки, индексы). Если база не инициализирована — оно **честно не стартует**, а
> не падает позже в 500.

---

## 7. Сайт (статика конструктора)

**Зачем:** конструктор — обычные HTML/CSS/JS без сборки. nginx будет отдавать их с диска.

```bash
cp -r /opt/healthdiary/repo/HealthDiary_Constructor/. /srv/healthdiary/constructor/
chown -R root:www-data /srv/healthdiary/constructor
chmod -R a+rX /srv/healthdiary/constructor
```

**Проверка:** в `/srv/healthdiary/constructor` есть `index.html`, `dashboard.html`, папки `js`, `css`.

> Почему копируем, а не отдаём прямо из репозитория: nginx не должен видеть `.git` и
> служебные файлы. Копия — только то, что нужно браузеру.

> Адрес API в JS уже настроен правильно: на реальном домене (не localhost) конструктор
> обращается к `/api/...` относительно своего адреса, локально — к `127.0.0.1:8080`.
> Ручная правка не нужна.

---

## 8. nginx и HTTPS

### 8.1. Конфиг

```bash
nano /etc/nginx/sites-available/healthdiary
```

```nginx
server {
    listen 80;
    listen [::]:80;
    server_name healthdiary-test.ru;

    # временно: certbot сам переделает на HTTPS
    root /srv/healthdiary/constructor;
    index index.html;
    location / { try_files $uri $uri/ =404; }
    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-Host $host;
    }
}
```

Подключить и проверить:

```bash
ln -s /etc/nginx/sites-available/healthdiary /etc/nginx/sites-enabled/healthdiary
rm -f /etc/nginx/sites-enabled/default
nginx -t
systemctl reload nginx
```

**Проверка:** `curl -sI http://healthdiary-test.ru/` → `200`, `curl -s -o /dev/null -w '%{http_code}' http://healthdiary-test.ru/api/surveys` → `401`.

### 8.2. Выпустить сертификат

```bash
certbot --nginx -d healthdiary-test.ru
```

certbot сам добавит `listen 443 ssl`, сертификаты и редирект с HTTP. Согласитесь на
редирект.

**Проверка:**

```bash
curl -sSI https://healthdiary-test.ru/api/surveys | grep -i strict-transport-security
curl -sS https://healthdiary-test.ru/ | head -5
```

> Почему `X-Forwarded-For $remote_addr`, а не `$proxy_add_x_forwarded_for`: второй
> дописывает заголовок, который прислал клиент, и тогда клиент подставит свой «IP» первым —
> так обходится лимит попыток входа. `$remote_addr` — адрес, который реально видит nginx.
>
> Почему `client_max_body_size` не забываем: определения опросов и файлы в базе знаний
> бывают крупными; без лимита nginx отдаст `413`. В полной конфигурации из
> `docs/deployment.md` стоит `25m`.

---

## 9. Проверки после запуска

```bash
BASE=https://healthdiary-test.ru

# 1) живость API
curl -s $BASE/api/health                      # {"status":"ok"}

# 2) защищённый эндпоинт без токена
curl -s -o /dev/null -w '%{http_code}\n' $BASE/api/surveys   # 401

# 3) Swagger закрыт в проде
curl -s -o /dev/null -w '%{http_code}\n' $BASE/v3/api-docs   # 401

# 4) статика на том же домене
curl -s -o /dev/null -w '%{http_code}\n' $BASE/               # 200

# 5) backend не слушает наружу
ss -ltnp | grep 8080                           # только 127.0.0.1:8080

# 6) в БД нет демо/секретов
cd /opt/healthdiary/repo && git grep -nE '^(APP_CRYPTO_KEY|APP_CRYPTO_EMAIL_HASH_KEY)=' -- ':!*.md' ':!*.example'
```

Дальше — глазами в браузере: открыть `https://healthdiary-test.ru/`, зарегистрировать
аккаунт (регистрация теперь не раскрывает, занята ли почта — после неё нужно войти),
войти, создать опрос.

> Без серверной сессии конструктор работает в локальном демо-режиме (данные в браузере).
> Для настоящей работы нужен вход через сервер.

---

## 10. Бэкапы

**Зачем:** если БД сломается или аккаунт удалят по ошибке, без дампа данные не вернуть.

> **Управляемая БД:** провайдер уже делает автоматические бэкапы (обычно за 7–30 дней) и
> восстанавливает по кнопке. Но они лежат **в том же аккаунте** — удалите базу или
> заблокируют аккаунт, и бэкапы уйдут вместе с ней. Поэтому свой дамп в S3 (10.1) всё
> равно нужен: это страховка от человеческой ошибки и смены провайдера.

```bash
# один дамп вручную (хост/порт/пользователь — из панели провайдера)
PGPASSWORD='<пароль>' pg_dump -h <host> -p <port> -U <user> -Fc <db> > /var/backups/healthdiary_$(date +%F).dump

# расписание: каждый день в 3:00
crontab -e
```

```cron
0 3 * * * PGPASSWORD='<пароль>' pg_dump -h <host> -p <port> -U <user> -Fc <db> > /var/backups/healthdiary_$(date +\%F).dump
```

Восстановление (проверьте на отдельной базе, не на боевой):

```bash
createdb -h <host> -p <port> -U <user> restore_check
pg_restore -h <host> -p <port> -U <user> -d restore_check /var/backups/healthdiary_2026-11-05.dump
```

### 10.1. Копия в облачное хранилище (S3)

**Зачем:** дамп на той же виртуалке — не резервная копия: умрёт диск — умрут и дампы.
У российских облаков есть S3-совместимое хранилище (Timeweb S3, Yandex Object Storage,
Selectel S3) — копируем туда.

```bash
apt install -y rclone
rclone config
# n (новый remote) → имя hd-backups → тип s3 → провайдер (Timeweb/Yandex/Selectel)
# → endpoint и ключи из панели → сохранить
```

В тот же crontab добавьте выгрузку:

```cron
5 3 * * * rclone copy /var/backups/ hd-backups:healthdiary-backups/ --include 'healthdiary_*.dump'
10 3 * * 0 rclone delete hd-backups:healthdiary-backups/ --min-age 30d
```

**Проверка:** `rclone ls hd-backups:healthdiary-backups/` показывает дампы; раз в месяц
скачайте один дамп и восстановите в `restore_check` (выше) — иначе «бэкап» может
оказаться пустым.

> Ключ шифрования (`APP_CRYPTO_KEY`) храните отдельно от дампов: без него расшифровать
> имена/почты/ответы из дампа нельзя. В репозитории `db/backup-encrypted.ps1` умеет делать
> шифрованные `.hdbackup` — на Linux используйте обычный `pg_dump` + защищённый каталог и
> S3.

---

## 11. Как выкатывать обновления

```bash
cd /opt/healthdiary/repo
sudo -u healthdiary git pull

# 1) новые миграции, если появились (пример: 27, 28, 29 — уже в снимке, но на старой базе нужны)
PGPASSWORD='<пароль>' psql -h <host> -p <port> -U <user> -d <db> -v ON_ERROR_STOP=1 -f db/migrations/27_survey_card.sql
# ... и так далее по номерам, которые ещё не применяли

# 2) пересобрать backend
cd backend-platform
export JAVA_HOME=/usr/lib/jvm/java-23-amazon-corretto
./gradlew bootJar --no-watch-fs

# 3) перезапустить сервис
systemctl restart healthdiary
systemctl status healthdiary --no-pager

# 4) обновить статику
cp -r /opt/healthdiary/repo/HealthDiary_Constructor/. /srv/healthdiary/constructor/
```

> Почему миграции — по одной и по порядку: каждая меняет схему для следующей. Пропустить
> нельзя — приложение проверяет схему на старте и не поднимется.

> Бэкап перед миграциями — обязательно.

---

## 12. Частые ошибки и что делать

| Симптом | Причина | Что сделать |
|---|---|---|
| Сервис падает, в логе «База данных недоступна» | PostgreSQL не запущен / неверный пароль / неверный `SPRING_DATASOURCE_URL` | `systemctl status postgresql`, проверить `backend.env`, `psql` вручную |
| Ошибка SSL / «The server does not support SSL» | управляемая БД требует TLS, а в URL нет `sslmode` | добавить `?sslmode=require` в `SPRING_DATASOURCE_URL` и `PGSSLMODE=require` в `psql` |
| Managed БД: «connection refused» / таймаут | в сети БД не разрешён IP виртуалки, либо БД в приватной сети | добавить IP виртуалки в allowlist БД; при приватной сети — подключить виртуалку к той же сети |
| `Too many connections` | мало соединений в тарифе managed БД | увеличить лимит в панели или уменьшить пул Hikari (`spring.datasource.hikari.maximum-pool-size`) |
| «База не инициализирована: не найдены объекты…» | Не применён снимок/миграции | bootstrap для пустой БД, миграции для существующей |
| `502 Bad Gateway` в браузере | backend не запущен или слушает другой порт | `systemctl status healthdiary`, `journalctl -u healthdiary`, `ss -ltnp \| grep 8080` |
| API отвечает, но браузер ругается «mixed content» | конструктор обращается к `http://` | проверить, что открываете по `https://`; адрес API уже относительный на реальном домене |
| `413 Request Entity Too Large` | nginx не пропускает размер тела | `client_max_body_size 25m;` в nginx |
| `429 Too Many Requests` | сработал лимит попыток | подождать окно (5–60 мин); проверить, что nginx перезаписывает `X-Forwarded-For` |
| Кириллица в именах «кракозябры» | данные заведены не в UTF-8 (часто PowerShell 5.1) | завести заново; исправить имя через `PUT /api/profile/{id}`; см. `docs/testing-guide.md` |
| После смены ключа никто не входит | изменили `APP_CRYPTO_EMAIL_HASH_KEY` | вернуть прежний ключ (он должен быть неизменным) |
| Демо-логин не пускает | демо-пароли удалены (правильно) | регистрация или `db/seed-demo.ps1` для тестового стенда |

---

## 13. Что осталось за рамками (не блокирует тестовый стенд)

- **RAG-админка:** серверный цикл проверки документов работает; Q&A, снимки, письма и
  поиск-полигон пока демо (для теста «выбор ответа → динамика» не нужны).
- **Мобильный APK:** собирать на машине с Android SDK с `-PreleaseApiBaseUrl=https://домен/`,
  подписать; без HTTPS release-сборка не ходит.
- **Скрипт `db/seed-demo.ps1`** — PowerShell: на Linux не запустится. Для тестового стенда
  запускайте его с Windows-машины против серверного API или создавайте аккаунты через
  регистрацию в браузере.
- **Скоринг** отложен: опросы без подсчёта баллов работают.

---

## 14. Итоговый чек-лист

- [ ] Облако выбрано российское, регион РФ; виртуалка 2 vCPU / 4 ГБ / 40–50 ГБ, Ubuntu 24.04, публичный IPv4
- [ ] Security group у провайдера и `ufw`: 22/80/443 открыты, 8080 закрыт
- [ ] Домен куплен у российского регистратора, A-запись указывает на виртуалку
- [ ] Пользователь `healthdiary`, каталоги созданы, репозиторий склонирован
- [ ] JDK 23, клиент `psql`, nginx, certbot установлены
- [ ] Управляемая PostgreSQL создана: PostgreSQL 16+, TLS, автобэкапы; доступ только с IP виртуалки
- [ ] Схема залита (`bootstrap.sh` или `psql -f schema_current.sql` + `reference_data.sql`); `zz_verify` без FAIL
- [ ] `backend.env` с двумя разными ключами, права `600 root:root`; `SPRING_DATASOURCE_URL` с хостом провайдера и `sslmode=require`
- [ ] `bootJar` собран, каталог `media/` существует и доступен `healthdiary`
- [ ] systemd-сервис запущен, в логе `emailHash=separate`, `Started Main`
- [ ] Статика в `/srv/healthdiary/constructor`, права `root:www-data`
- [ ] nginx проксирует `/api/` и отдаёт `/`, сертификат Let's Encrypt получен, HSTS в заголовках
- [ ] Проверки: `/api/health` 200, `/api/surveys` 401, `/v3/api-docs` 401, `/` 200, 8080 только localhost
- [ ] Бэкап по cron + копия в S3 российского облака; восстановление проверено
- [ ] Регистрация и вход через браузер работают
- [ ] Данные (в т.ч. персональные) хранятся в РФ (152-ФЗ)
