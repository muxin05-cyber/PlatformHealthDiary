package org.backend.service;

import org.backend.exception.InvalidProfileVersionException;

/**
 * Версия профиля пациента для оптимистической блокировки
 * ({@code PUT /api/profile/{accountId}}, заголовок {@code If-Match}).
 *
 * Версия — это {@code users.patient_profiles.updated_at} в epoch millis,
 * то же самое число, которое {@code ProfileDto.updatedAt} отдаёт GET и
 * PUT. Клиент запоминает его из ответа и присылает обратно в
 * {@code If-Match}: так сервер узнаёт, что правка основана на той
 * версии, которую он видел, и не затирает чужое изменение.
 *
 * Значения {@code If-Match}:
 * <ul>
 *   <li>{@code 1730000000123} — «голая» версия;</li>
 *   <li>{@code "1730000000123"} — то же в кавычках, как ETag (сервер
 *       сам отдаёт такой ETag в ответах GET/PUT);</li>
 *   <li>{@code 0} — допустимая версия: профиля на сервере ещё нет
 *       (GET вернул {@code updatedAt = 0}) или он никогда не менялся;</li>
 *   <li>отрицательное число, мусор, пустая строка, {@code *} и слабый
 *       тег {@code W/"…"} — ошибка разбора ({@code 400}).</li>
 * </ul>
 *
 * Класс чистый (без Spring и БД), поэтому покрыт обычными JVM-тестами
 * ({@code ProfileVersionTest}); тела ответов 400/412/428 формирует
 * {@code ProfileService} через {@code ApiException}.
 */
public final class ProfileVersion {

    /** Имя заголовка с версией профиля. */
    public static final String HEADER = "If-Match";

    /**
     * 428: профиль на сервере уже есть, но клиент не прислал версию.
     * Без версии нельзя отличить «первое сохранение» от «правки на
     * устаревшей копии», поэтому запись не выполняется.
     */
    public static final String MISSING_MESSAGE =
            "Не передан заголовок If-Match с версией профиля: профиль уже существует, "
                    + "получите его через GET /api/profile и пришлите updatedAt в If-Match";

    /**
     * 412: серверная версия новее присланной — профиль правили с другого
     * устройства (или прошлый PUT успел раньше). Данные не перезаписаны.
     */
    public static final String STALE_MESSAGE =
            "Профиль изменён на другом устройстве — получите актуальную версию "
                    + "(GET /api/profile) и повторите сохранение";

    private final long epochMillis;

    private ProfileVersion(long epochMillis) {
        this.epochMillis = epochMillis;
    }

    /** Версия из уже известного числа (например, {@code ProfileDto.updatedAt}). */
    public static ProfileVersion of(long epochMillis) {
        if (epochMillis < 0) {
            throw new InvalidProfileVersionException(
                    "Версия профиля не может быть отрицательной: " + epochMillis
            );
        }
        return new ProfileVersion(epochMillis);
    }

    /**
     * Разбор значения {@code If-Match}.
     *
     * @param raw заголовок как пришёл: {@code null}, пустой, число или
     *            число в кавычках
     * @throws InvalidProfileVersionException если строку нельзя
     *         истолковать как версию профиля (это {@code 400})
     */
    public static ProfileVersion parse(String raw) {
        if (raw == null) {
            throw new InvalidProfileVersionException(
                    "Заголовок If-Match пуст: ожидается версия профиля в epoch millis"
            );
        }

        String value = raw.trim();

        if (value.isEmpty()) {
            throw new InvalidProfileVersionException(
                    "Заголовок If-Match пуст: ожидается версия профиля в epoch millis"
            );
        }

        // ETag-форма: "1730000000123". Пробелы внутри кавычек допускаем,
        // чтобы не зависеть от того, как прокси переписал заголовок.
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1).trim();
        }

        long parsed;
        try {
            parsed = Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new InvalidProfileVersionException(
                    "Заголовок If-Match не является версией профиля (epoch millis): " + raw
            );
        }

        if (parsed < 0) {
            throw new InvalidProfileVersionException(
                    "Версия профиля не может быть отрицательной: " + raw
            );
        }

        return new ProfileVersion(parsed);
    }

    /**
     * Серверная версия новее присланной клиентом — значит, клиент правил
     * устаревшую копию. Равенство («та же версия») и случай «клиент
     * впереди сервера» конфликтом не считаются: запись разрешается.
     */
    public static boolean isStale(long serverVersion, long ifMatchVersion) {
        return serverVersion > ifMatchVersion;
    }

    /** Версия в epoch millis. */
    public long toEpochMilli() {
        return epochMillis;
    }

    /** Значение для заголовка {@code ETag}: {@code "1730000000123"}. */
    public String toETag() {
        return "\"" + epochMillis + "\"";
    }

    @Override
    public String toString() {
        return Long.toString(epochMillis);
    }
}
