#!/usr/bin/env bash
# deploy-server.sh — обновление стенда HealthDiary на сервере (survey-hub.ru).
#
# Что делает, по порядку:
#   1) git pull в /opt/healthdiary/repo (от пользователя healthdiary);
#   2) чинит владельца каталогов сборки (после ручных запусков от root в них
#      остаются чужие файлы, и сборка от healthdiary падает);
#   3) сохраняет ПРОШЛЫЙ jar в /opt/healthdiary/backups (current.jar + копия с датой);
#   4) останавливает службу — jar, из которого она работает, дальше перезаписывается,
#      а JVM читает классы из него по требованию: если пересобрать на живой службе,
#      при остановке она сыплет ClassNotFoundException (проверено 14.11.2026);
#   5) собирает jar профиля prod (bootJar) от healthdiary с JDK 23; если сборка
#      сорвалась — возвращает current.jar и поднимает службу обратно;
#   6) обновляет статику конструктора в /srv/healthdiary/constructor (rsync);
#   7) проверяет конфиг nginx, запускает службу и ждёт HTTP-ответ API до 120 с;
#   8) проверяет сайт и port 8080; при провале — лог и подсказка про откат.
#
# Запуск (от root):
#   sudo bash /opt/healthdiary/repo/tools/deploy-server.sh
#
# Перед запуском службы скрипт проверяет, что в /etc/healthdiary/backend.env задан
# DB_PASSWORD: с профилем prod пустой пароль БД — не запасной вариант, а осознанный
# отказ (см. application-prod.properties), иначе служба не поднимется.
#
# Откат: cp /opt/healthdiary/backups/current.jar <путь к jar> && systemctl restart healthdiary

set -euo pipefail

# Шаг git pull может заменить этот самый файл в репозитории, пока bash его читает.
# Поэтому скрипт сначала копирует себя в /tmp и перезапускается уже оттуда.
if [ "${HD_DEPLOY_REEXEC:-}" != "1" ]; then
  cp -f "$0" /tmp/hd-deploy-server.sh
  HD_DEPLOY_REEXEC=1 exec bash /tmp/hd-deploy-server.sh "$@"
fi

REPO_DIR="${REPO_DIR:-/opt/healthdiary/repo}"
STATIC_DIR="${STATIC_DIR:-/srv/healthdiary/constructor}"
SERVICE="${SERVICE:-healthdiary}"
BACKUP_DIR="${BACKUP_DIR:-/opt/healthdiary/backups}"
ENV_FILE="${ENV_FILE:-/etc/healthdiary/backend.env}"
DOMAIN="${DOMAIN:-survey-hub.ru}"
JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-23-amazon-corretto}"
API_URL="${API_URL:-http://127.0.0.1:8080/api/auth/registration-options}"
WAIT_SECONDS="${WAIT_SECONDS:-120}"

say() { printf '\n=== %s\n' "$*"; }
fail() { printf '\n!!! %s\n' "$*" >&2; exit 1; }

[ "$(id -u)" = "0" ] || fail "Запускайте от root: sudo bash $0"
[ -d "$REPO_DIR/.git" ] || fail "Не найден git-репозиторий: $REPO_DIR"
[ -x "$JAVA_HOME/bin/java" ] || fail "Не найден JDK: $JAVA_HOME/bin/java (задайте JAVA_HOME=...)"

say "1/8 Код: git pull"
sudo -u healthdiary git -C "$REPO_DIR" pull --ff-only
sudo -u healthdiary git -C "$REPO_DIR" log --oneline -1

say "2/8 Владелец каталогов сборки"
chown -R healthdiary:healthdiary \
  "$REPO_DIR/backend-platform/build" \
  "$REPO_DIR/backend-platform/.gradle" 2>/dev/null || true

JAR="$REPO_DIR/backend-platform/build/libs/backend-platform-1.0-SNAPSHOT.jar"

say "3/8 Резервная копия текущего jar"
mkdir -p "$BACKUP_DIR"
if [ -f "$JAR" ]; then
  if [ -f "$BACKUP_DIR/current.jar" ]; then
    cp -p "$BACKUP_DIR/current.jar" "$BACKUP_DIR/backend-$(date +%Y%m%d_%H%M%S).jar"
  fi
  cp -p "$JAR" "$BACKUP_DIR/current.jar"
  echo "точка отката: $BACKUP_DIR/current.jar ($(stat -c%s "$JAR") байт)"
else
  echo "прежнего jar нет — откатываться будет некуда"
fi

say "4/8 Проверка конфигурации и остановка службы"
grep -q '^DB_PASSWORD=' "$ENV_FILE" \
  || fail "В $ENV_FILE нет DB_PASSWORD: профиль prod с пустым паролем БД не стартует. Добавьте строку и повторите — служба ещё работает, ничего не тронуто."
nginx -t
systemctl stop "$SERVICE" || true

say "5/8 Сборка jar (bootJar, профиль prod)"
if ! sudo -u healthdiary env JAVA_HOME="$JAVA_HOME" \
  sh -c "cd '$REPO_DIR/backend-platform' && ./gradlew bootJar --no-watch-fs --console=plain"; then
  echo "Сборка не удалась — возвращаю прежний jar и поднимаю службу" >&2
  if [ -f "$BACKUP_DIR/current.jar" ]; then cp -p "$BACKUP_DIR/current.jar" "$JAR"; fi
  systemctl start "$SERVICE" || true
  fail "bootJar не собрался (лог Gradle выше), служба поднята на прежнем jar"
fi
[ -f "$JAR" ] || fail "После сборки нет файла $JAR"

say "6/8 Статика конструктора"
rsync -a --delete "$REPO_DIR/HealthDiary_Constructor/" "$STATIC_DIR/"
REPO_SUM=$(md5sum "$REPO_DIR/HealthDiary_Constructor/js/builder-connection-routing.js" | cut -d' ' -f1)
SERVED_SUM=$(md5sum "$STATIC_DIR/js/builder-connection-routing.js" | cut -d' ' -f1)
[ "$REPO_SUM" = "$SERVED_SUM" ] || fail "Статика скопировалась не полностью"
echo "js/builder-connection-routing.js md5: $SERVED_SUM"

say "7/8 Запуск службы"
systemctl start "$SERVICE"

# systemd отвечает «active» сразу после старта процесса, а Tomcat слушает порт
# через несколько секунд. Поэтому ждём именно HTTP-ответ, а не статус службы.
printf 'ждём ответ API'
api_code="000"
for _ in $(seq 1 $((WAIT_SECONDS / 2))); do
  sleep 2
  api_code=$(curl -sS -o /dev/null -m 3 -w '%{http_code}' "$API_URL" 2>/dev/null || echo 000)
  if [ "$api_code" = "200" ]; then break; fi
  printf '.'
  systemctl is-active --quiet "$SERVICE" || { printf '\n'; fail "Служба $SERVICE упала при старте (журнал ниже)"; }
done
printf '\n'

say "8/8 Проверки"
journalctl -u "$SERVICE" -n 12 --no-pager | tail -12
ss -ltnp 2>/dev/null | grep -q ':8080' && echo "порт 8080 слушается" || echo "ВНИМАНИЕ: порт 8080 не слушается"
site_code=$(curl -sS -o /dev/null -m 10 -w '%{http_code}' "https://$DOMAIN/builder.html" 2>/dev/null || echo 000)
echo "API  $API_URL → $api_code (ожидается 200)"
echo "Сайт https://$DOMAIN/builder.html → $site_code (ожидается 200)"

if [ "$api_code" != "200" ] || [ "$site_code" != "200" ]; then
  echo
  echo "--- журнал службы (60 строк) ---"
  journalctl -u "$SERVICE" -n 60 --no-pager
  fail "Проверки не прошли: API=$api_code, сайт=$site_code. Откат: cp $BACKUP_DIR/current.jar $JAR && systemctl restart $SERVICE"
fi

printf '\nГотово. Код на сервере, jar пересобран, статика обновлена, служба перезапущена.\n'
printf 'Резервный jar (предыдущая версия): %s/current.jar\n' "$BACKUP_DIR"
