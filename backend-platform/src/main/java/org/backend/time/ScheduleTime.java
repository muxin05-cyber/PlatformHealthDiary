package org.backend.time;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Единственный источник «сегодня» и «сейчас» для всего расписания.
 *
 * <h2>Зачем</h2>
 *
 * До этого компонента «сегодня» считалось в трёх зонах: {@code /api/surveys}
 * и {@code SurveyService} — по UTC, статистика и кабинет врача — по
 * {@code Europe/Moscow}, генератор — по зоне расписания назначения (при
 * пустой/битой зоне молча по UTC), а {@code AssignmentService} проверял
 * «есть ли прохождение на сегодня» жёстко по Москве. Ночью 00:00–03:00 MSK
 * список, календарь и кабинет показывали разные дни одного и того же
 * прохождения.
 *
 * Теперь зона расписания одна и берётся из {@code app.schedule.timezone}
 * (переменная окружения {@code APP_SCHEDULE_TIMEZONE}, по умолчанию
 * {@code Europe/Moscow}). Время — через бин {@link Clock}
 * ({@link org.backend.config.ClockConfig}), поэтому «сегодня» в тестах
 * управляется фиксированными/подвижными часами, без {@code Thread.sleep}.
 *
 * <h2>Зона и её проверка</h2>
 *
 * Значение проверяется при создании бина: пустое или несуществующее имя
 * IANA — {@link IllegalStateException} с понятным текстом, то есть
 * приложение не стартует с расписанием «непонятно где». Молчаливая
 * подстановка зоны по умолчанию для конфигурации запрещена: сломать
 * конфиг незаметно хуже, чем не запуститься.
 *
 * <h2>Зона отдельного назначения</h2>
 *
 * У назначения есть своя зона ({@code survey_assignment_schedules.timezone_name}) —
 * её пишет {@code AssignmentService} из {@code meta.schedule.timezone}.
 * Если её нет или она битая (старые данные), {@link #zoneOrDefault(String)}
 * возвращает зону расписания по умолчанию и пишет {@code WARN}. Одинаковый
 * битый {@code timezone_name} предупреждает один раз за жизнь процесса,
 * чтобы обращение к списку прохождений не заливало лог.
 */
@Component
public class ScheduleTime {

    /** Имя настройки: та же строка используется в {@code application.properties}. */
    public static final String TIMEZONE_PROPERTY = "app.schedule.timezone";

    /** Зона по умолчанию: расписание пациента — московское время. */
    public static final String DEFAULT_TIMEZONE = "Europe/Moscow";

    private static final Logger log = LoggerFactory.getLogger(ScheduleTime.class);

    private final ZoneId zone;
    private final Clock clock;

    /** Уже предупреждали про эти битые значения {@code timezone_name}. */
    private final Set<String> warnedZones = ConcurrentHashMap.newKeySet();

    public ScheduleTime(
            @Value("${" + TIMEZONE_PROPERTY + ":" + DEFAULT_TIMEZONE + "}") String timezone,
            Clock clock
    ) {
        this.zone = parseZone(timezone);
        this.clock = Objects.requireNonNull(clock, "clock");
        log.info("Зона расписания: {}", zone.getId());
    }

    /** Зона расписания по умолчанию (из {@code app.schedule.timezone}). */
    public ZoneId zone() {
        return zone;
    }

    /** Сегодня в зоне расписания по умолчанию. */
    public LocalDate today() {
        return today(zone);
    }

    /**
     * Сегодня в конкретной зоне — для назначения со своей зоной.
     * Зона не может быть {@code null}: вызывающий обязан её разрешить
     * через {@link #zoneOrDefault(String)}, а не молча получить UTC.
     */
    public LocalDate today(ZoneId zone) {
        return LocalDate.now(clock.withZone(Objects.requireNonNull(zone, "zone")));
    }

    /** Сейчас в зоне расписания по умолчанию (смещение — по правилам зоны). */
    public OffsetDateTime now() {
        return OffsetDateTime.now(clock.withZone(zone));
    }

    /**
     * Календарная дата момента в зоне расписания (то же правило, что
     * у {@link #today()}). {@code null} остаётся {@code null}.
     */
    public LocalDate dateOf(OffsetDateTime moment) {
        return moment == null ? null : moment.atZoneSameInstant(zone).toLocalDate();
    }

    /**
     * Зона из {@code timezone_name} назначения; пустое, битое или
     * {@code null} значение заменяется зоной расписания с {@code WARN}.
     *
     * Молчаливый UTC, который был в генераторе, убран: он превращал
     * расписание «09:00» в «12:00 по Москве» и давал вчерашнюю дату
     * ночным прохождениям.
     */
    public ZoneId zoneOrDefault(String timezoneName) {

        if (timezoneName == null || timezoneName.isBlank()) {
            warnOnce("", "Расписание без часового пояса (timezone_name пуст): использую зону "
                    + zone.getId());
            return zone;
        }

        String name = timezoneName.trim();

        try {
            return ZoneId.of(name);
        } catch (DateTimeException e) {
            warnOnce("name:" + name, "Неизвестная зона расписания timezone_name=" + name
                    + ": использую зону " + zone.getId());
            return zone;
        }
    }

    /**
     * Проверка имени зоны для конфигурации: пусто или мусор — исключение
     * с текстом, чтобы приложение упало на старте, а не считало время
     * «где-то».
     */
    static ZoneId parseZone(String raw) {

        String name = raw == null ? "" : raw.trim();

        if (name.isEmpty()) {
            throw new IllegalStateException(
                    "Не задана зона расписания (" + TIMEZONE_PROPERTY + "). "
                            + "Укажите IANA-зону, например " + DEFAULT_TIMEZONE
            );
        }

        try {
            return ZoneId.of(name);
        } catch (DateTimeException e) {
            throw new IllegalStateException(
                    "Неизвестная зона расписания " + TIMEZONE_PROPERTY + "=" + name
                            + ": ожидается IANA-зона, например " + DEFAULT_TIMEZONE
                            + ", Asia/Novosibirsk, Pacific/Kiritimati",
                    e
            );
        }
    }

    private void warnOnce(String key, String message) {
        if (warnedZones.add(key)) {
            log.warn(message);
        }
    }
}
