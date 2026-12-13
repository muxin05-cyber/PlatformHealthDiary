package org.backend.service;

import org.backend.dto.TelemetryErrorRequestDto;
import org.backend.exception.ApiErrors;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Очистка и ограничение анонимного отчёта об ошибке до записи в БД
 * ({@code POST /api/telemetry/errors}, миграция 41).
 *
 * <p><b>Зачем.</b> Отчёт приходит с чужого устройства и пишется в БД
 * как есть, если его не почистить: в тексте исключения регулярно оказываются
 * почта пользователя, токен авторизации, ссылка с {@code ?token=…}. Отчёт
 * анонимный по замыслу, поэтому PII из него вырезается на сервере — до
 * INSERT и до любого лога.
 *
 * <p><b>Что делается:</b>
 * <ul>
 *   <li>текстовые поля обрезаются по длине: {@code message} — 2048 символов
 *       (2 КБ), {@code stack} — 16384 (16 КБ), {@code errorType} — 300,
 *       {@code clientId} — 128, {@code appVersion}/{@code platform} — 50,
 *       {@code osVersion} — 100, {@code device} — 200;</li>
 *   <li>в текстовых полях маскируются email, {@code Bearer}-токены, JWT и
 *       значения ключей вида {@code token=…}, {@code password=…},
 *       {@code api_key: …} — заменяются на {@code [email]}/{@code [token]};</li>
 *   <li>{@code breadcrumbs}: не больше 100 записей, в каждой {@code name} и
 *       {@code detail} — до 200 символов (тоже с маскировкой); пустые записи
 *       (ни времени, ни имени, ни подробности) отбрасываются;</li>
 *   <li>{@code kind} приводится к нижнему регистру и проверяется по словарю
 *       {@code crash / error / anr / log}: неизвестное значение — 400, а не
 *       строка, которую потом не отфильтровать в панели.</li>
 * </ul>
 *
 * <p><b>Почему маскировка применяется ко всем текстовым полям, а не только к
 * {@code message}/{@code stack}.</b> Контракт требует маскировать эти два
 * поля, но клиент может по ошибке положить почту в {@code device} или в
 * {@code clientId} — дешевле прогнать один и тот же фильтр по всем строкам,
 * чем объяснять потом, почему в телеметрии есть адрес пользователя.
 *
 * <p><b>Обрезка, а не отказ.</b> Слишком длинный {@code stack} — обычное дело
 * (вложенные исключения с фреймворками), и терять из-за него весь отчёт
 * бессмысленно: сохраняем начало, которое как раз и показывает, где упало.
 * Неизвестный {@code kind} — наоборот, ошибка клиента: такая строка не
 * попадает ни в один фильтр панели.
 *
 * <p>Класс без Spring и без БД: чистая функция над телом запроса, поэтому
 * проверяется unit-тестом.
 */
public final class TelemetrySanitizer {

    /** Допустимые виды записи — словарь контракта и CHECK в миграции 41. */
    public static final List<String> KINDS = List.of("crash", "error", "anr", "log");

    private static final Set<String> KIND_SET = Set.copyOf(KINDS);

    /** {@code message}: 2 КБ текста. */
    public static final int MAX_MESSAGE_CHARS = 2048;

    /** {@code stack}: 16 КБ текста — хватает на вложенные исключения. */
    public static final int MAX_STACK_CHARS = 16_384;

    /** {@code errorType}: имя класса исключения. */
    public static final int MAX_ERROR_TYPE_CHARS = 300;

    /** {@code clientId}: хэш установки. */
    public static final int MAX_CLIENT_ID_CHARS = 128;

    /** {@code appVersion}. */
    public static final int MAX_APP_VERSION_CHARS = 50;

    /** {@code platform} ({@code android}, {@code ios}, …). */
    public static final int MAX_PLATFORM_CHARS = 50;

    /** {@code osVersion}. */
    public static final int MAX_OS_VERSION_CHARS = 100;

    /** {@code device}: модель устройства. */
    public static final int MAX_DEVICE_CHARS = 200;

    /** Сколько записей {@code breadcrumbs} принимается: остальные отбрасываются. */
    public static final int MAX_BREADCRUMBS = 100;

    /** Длина {@code name}/{@code detail} одной записи {@code breadcrumbs}. */
    public static final int MAX_BREADCRUMB_CHARS = 200;

    /** 400: {@code kind} не передан вовсе. */
    public static final String KIND_REQUIRED =
            "Не указан вид отчёта (kind): ожидается crash, error, anr или log";

    /** 400: {@code kind} передан, но не из словаря. */
    public static final String KIND_UNKNOWN =
            "Неверный вид отчёта (kind): ожидается crash, error, anr или log";

    /** Маска email. Умышленно простая: цель — не собрать адрес, а не сохранить его. */
    private static final Pattern EMAIL =
            Pattern.compile("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}");

    /** {@code Authorization: Bearer <token>} в тексте стека/сообщения. */
    private static final Pattern BEARER =
            Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._\\-+/=]{8,}");

    /** JWT: три base64url-сегмента, первый всегда начинается с {@code eyJ}. */
    private static final Pattern JWT =
            Pattern.compile("\\beyJ[A-Za-z0-9_\\-]{5,}\\.[A-Za-z0-9_\\-]{5,}(?:\\.[A-Za-z0-9_\\-]{4,})?");

    /**
     * Значения «секретных» ключей в тексте: {@code token=…},
     * {@code password: "…"}, {@code api_key=…}, {@code Cookie: …}.
     */
    private static final Pattern SECRET_VALUE = Pattern.compile(
            "(?i)\\b(token|password|passwd|pwd|secret|api[_-]?key|auth[_-]?key"
                    + "|access[_-]?token|refresh[_-]?token|authorization|session[_-]?id"
                    + "|cookie|client[_-]?secret)\\b\\s*[:=]\\s*"
                    + "(?:\"[^\"]*\"|'[^']*'|[^\\s,;&\"']+)"
    );

    private static final String EMAIL_MASK = "[email]";
    private static final String TOKEN_MASK = "[token]";

    private TelemetrySanitizer() {
    }

    /**
     * Проверяет и очищает отчёт.
     *
     * @param request тело запроса (может быть {@code null} — тогда отчёт пуст)
     * @return очищенные значения, готовые к записи
     * @throws org.backend.exception.ApiException 400, если {@code kind} не
     *                                             передан или неизвестен
     */
    public static Sanitized normalize(TelemetryErrorRequestDto request) {
        TelemetryErrorRequestDto source = request == null
                ? new TelemetryErrorRequestDto(null, null, null, null, null, null,
                        null, null, null, null, null, null)
                : request;

        String kind = kind(source.kind());

        return new Sanitized(
                clean(source.clientId(), MAX_CLIENT_ID_CHARS),
                clean(source.appVersion(), MAX_APP_VERSION_CHARS),
                source.versionCode() == null || source.versionCode() < 0
                        ? null
                        : source.versionCode(),
                clean(source.platform(), MAX_PLATFORM_CHARS),
                clean(source.osVersion(), MAX_OS_VERSION_CHARS),
                clean(source.device(), MAX_DEVICE_CHARS),
                kind,
                clean(source.errorType(), MAX_ERROR_TYPE_CHARS),
                clean(source.message(), MAX_MESSAGE_CHARS),
                clean(source.stack(), MAX_STACK_CHARS),
                source.occurredAt(),
                breadcrumbs(source.breadcrumbs())
        );
    }

    /**
     * {@code kind} в нормальном виде: без пробелов, нижним регистром,
     * из словаря. 400, если пусто или не из словаря — значение уходит в
     * CHECK БД, и строка с опечаткой испортила бы фильтры панели.
     */
    public static String kind(String raw) {
        String value = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);

        if (value.isEmpty()) {
            throw ApiErrors.badRequest(KIND_REQUIRED);
        }

        if (!KIND_SET.contains(value)) {
            throw ApiErrors.badRequest(KIND_UNKNOWN);
        }

        return value;
    }

    /**
     * Маскировка email и токенов в свободном тексте.
     *
     * <p>Порядок важен: сначала email (часть «секретного» значения может быть
     * адресом), затем {@code Bearer}/{@code JWT}, затем {@code key=value} —
     * так {@code token=user@example.test} превращается в {@code token=[token]},
     * а не в {@code token=[email]}.
     *
     * @param text исходный текст; {@code null} возвращается как {@code null}
     */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }

        String masked = EMAIL.matcher(text).replaceAll(EMAIL_MASK);
        masked = BEARER.matcher(masked).replaceAll("Bearer " + TOKEN_MASK);
        masked = JWT.matcher(masked).replaceAll(TOKEN_MASK);

        return SECRET_VALUE.matcher(masked).replaceAll("$1=" + TOKEN_MASK);
    }

    /**
     * Обрезка строки по длине без разрыва суррогатной пары (эмодзи в тексте
     * исключения не должны превратиться в битый символ).
     *
     * @param value исходное значение
     * @param max   предел в символах (не меньше 1)
     * @return значение не длиннее {@code max}; {@code null}, если пусто
     */
    public static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }

        if (value.length() <= max) {
            return value;
        }

        int cut = max;

        if (cut > 0
                && Character.isHighSurrogate(value.charAt(cut - 1))
                && cut < value.length()
                && Character.isLowSurrogate(value.charAt(cut))) {
            cut--;
        }

        return value.substring(0, cut);
    }

    /**
     * Строковое поле: пробелы по краям снимаются, пустое становится
     * {@code null} (в БД — NULL, а не пустая строка), затем маскировка и
     * обрезка.
     */
    static String clean(String value, int max) {
        if (value == null) {
            return null;
        }

        String trimmed = value.strip();

        if (trimmed.isEmpty()) {
            return null;
        }

        return truncate(mask(trimmed), max);
    }

    /** Хлебные крошки: маскировка, обрезка полей и отбрасывание пустых записей. */
    static List<Breadcrumb> breadcrumbs(List<TelemetryErrorRequestDto.Breadcrumb> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }

        List<Breadcrumb> result = new ArrayList<>(Math.min(raw.size(), MAX_BREADCRUMBS));

        for (TelemetryErrorRequestDto.Breadcrumb item : raw) {
            if (item == null) {
                continue;
            }

            Breadcrumb breadcrumb = new Breadcrumb(
                    item.at() == null ? null : item.at().toString(),
                    clean(item.name(), MAX_BREADCRUMB_CHARS),
                    clean(item.detail(), MAX_BREADCRUMB_CHARS)
            );

            if (breadcrumb.at() == null && breadcrumb.name() == null && breadcrumb.detail() == null) {
                continue;
            }

            result.add(breadcrumb);

            if (result.size() == MAX_BREADCRUMBS) {
                break;
            }
        }

        return List.copyOf(result);
    }

    /**
     * Очищенный отчёт: то, что действительно уходит в
     * {@code ops.telemetry_errors} (кроме хэша IP — его считает сервис).
     */
    public record Sanitized(
            String clientHash,
            String appVersion,
            Integer versionCode,
            String platform,
            String osVersion,
            String device,
            String kind,
            String errorType,
            String message,
            String stack,
            OffsetDateTime occurredAt,
            List<Breadcrumb> breadcrumbs
    ) {
    }

    /**
     * Запись {@code breadcrumbs} после очистки.
     *
     * @param at     время события строкой ISO-8601 ({@link OffsetDateTime#toString()})
     *               или {@code null}: в jsonb хранится именно строка, и
     *               сериализация не зависит от настроек ObjectMapper
     */
    public record Breadcrumb(
            String at,
            String name,
            String detail
    ) {
    }
}
