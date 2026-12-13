package org.backend.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.UriUtils;
import org.springframework.web.util.UrlPathHelper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Нормализованный путь запроса — один и тот же для всех серверных фильтров
 * (аудит P1-1).
 *
 * <h2>Зачем</h2>
 *
 * <p>{@code HttpServletRequest.getRequestURI()} отдаёт <b>сырой</b> путь:
 * параметры сегментов ({@code /api/superadmin;x/users}), повторные слэши
 * ({@code //api//superadmin/users}) и percent-кодирование
 * ({@code %2e}) в нём остаются. Spring MVC маршрутизирует уже
 * нормализованный путь, поэтому фильтр, который решает «пускать ли без
 * роли» или «какой лимит применить» по сырому значению, может разойтись
 * с контроллером: запрос без роли доходил бы до панели, а правило лимита
 * входа не срабатывало.
 *
 * <p>Путь берётся тем же способом, что у MVC:
 * {@link UrlPathHelper#defaultInstance} → {@code getPathWithinApplication}
 * (снимает context path, декодирует percent-эскейпы и вырезает
 * {@code ;}-параметры). Сверх этого путь нормализуется так, как его понял
 * бы роутер: повторные слэши схлопываются, сегменты {@code .} удаляются,
 * {@code ..} поднимает уровень, хвостовой слэш снимается.
 *
 * <p>Значение используется только для матчинга правил. В ответ и в лог
 * оно не попадает, а сами правила остаются прежними.
 */
final class RequestPaths {

    /**
     * Тот же helper, что у Spring MVC по умолчанию: снимает context path,
     * декодирует URI и удаляет {@code ;}-параметры.
     */
    private static final UrlPathHelper URL_PATH_HELPER = UrlPathHelper.defaultInstance;

    private RequestPaths() {
    }

    /**
     * Путь запроса без context path, параметров сегментов и лишних слэшей.
     *
     * <p>Percent-декодирование уже сделал {@link UrlPathHelper}: повторно
     * декодировать нельзя — {@code %252e} превратился бы в {@code .}, хотя
     * MVC видит литерал {@code %2e} и такого пути не маршрутизирует.
     *
     * @return нормализованный путь; {@code "/"} для пустого
     */
    static String of(HttpServletRequest request) {
        try {
            return normalize(URL_PATH_HELPER.getPathWithinApplication(request), false);
        } catch (RuntimeException e) {
            // Битая кодировка/URI: Tomcat ответил бы 400 раньше MVC. Для
            // проверки прав такой запрос всё равно не должен выглядеть
            // «обычным путём» — нормализуем сырое значение с декодированием.
            return normalize(request.getRequestURI(), true);
        }
    }

    /**
     * Нормализация уже извлечённого пути (чистая функция, проверяется
     * юнит-тестами). Строка может быть и сырой: percent-эскейпы декодируются
     * один раз.
     */
    static String of(String rawPath) {
        return normalize(rawPath, true);
    }

    private static String normalize(String rawPath, boolean decode) {
        if (rawPath == null || rawPath.isEmpty()) {
            return "/";
        }

        String source = decode ? decode(rawPath) : rawPath;
        String[] segments = source.split("/", -1);
        Deque<String> stack = new ArrayDeque<>(segments.length);

        for (String raw : segments) {
            String segment = stripPathParameters(raw);

            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }

            if ("..".equals(segment)) {
                if (!stack.isEmpty()) {
                    stack.removeLast();
                }
                continue;
            }

            stack.addLast(segment);
        }

        return stack.isEmpty() ? "/" : "/" + String.join("/", stack);
    }

    /** {@code ;jsessionid=…} и прочие параметры сегмента в путь не входят. */
    private static String stripPathParameters(String segment) {
        int semicolon = segment.indexOf(';');
        return semicolon < 0 ? segment : segment.substring(0, semicolon);
    }

    /**
     * Percent-декодирование: {@code %2e} → {@code .}, {@code %2f} → {@code /}
     * (последнее Tomcat по умолчанию отвергает, но фильтр не должен зависеть
     * от его настроек). Битый эскейп оставляем как есть — 400 вернёт
     * контейнер.
     */
    private static String decode(String path) {
        try {
            return UriUtils.decode(path, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return path;
        }
    }
}
