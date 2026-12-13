package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/**
 * Ответ Советчика вместе с темой вопроса.
 *
 * <h2>Зачем</h2>
 *
 * Раньше {@code POST /api/helper/advice} отдавал просто текст ответа, и
 * клиент не мог отличить «медицинский разбор» от ответа на бытовой или
 * технический вопрос. Теперь сервер сам классифицирует вопрос: на
 * вопрос не про здоровье он отвечает коротко (1–2 предложения, не больше
 * трёх — {@code ChatService} обрезает ответ модели) и помечает его тегом.
 *
 * <h2>Контракт (аддитивный)</h2>
 *
 * Поле {@code answer} — прежний текст ответа. Поля {@code topic} и {@code tag}
 * добавлены <b>в конец</b> объекта и не меняют существующий контракт:
 * <ul>
 *   <li>{@code topic} — {@code "health"} или {@code "non_health"};</li>
 *   <li>{@code tag} — {@value #NON_HEALTH_TAG} для не медицинского вопроса,
 *       {@code null} для медицинского.</li>
 * </ul>
 *
 * <p><b>Как клиент получает JSON.</b> Мобильное приложение читает тело
 * {@code POST /api/helper/advice} как сырой текст и показывает его в чате,
 * поэтому по умолчанию (без заголовка {@code Accept} или с любым другим
 * {@code Accept}) сервер по-прежнему отдаёт {@code text/plain} с одним
 * текстом ответа. JSON с этим DTO отдаётся только тем, кто явно попросил
 * {@code Accept: application/json} — это и есть аддитивное расширение:
 * старый клиент ничего не замечает, новый получает тему и тег.
 *
 * @param answer текст ответа для показа в чате;
 * @param topic  {@value #TOPIC_HEALTH} | {@value #TOPIC_NON_HEALTH};
 * @param tag    метка «не про здоровье» или {@code null}.
 */
@JsonPropertyOrder({"answer", "topic", "tag"})
public record HelperAdviceDto(String answer, String topic, String tag) {

    /** Вопрос относится к здоровью. */
    public static final String TOPIC_HEALTH = "health";

    /** Вопрос не относится к здоровью (бытовой, технический, шутка, математика). */
    public static final String TOPIC_NON_HEALTH = "non_health";

    /**
     * Текст тега для не медицинского вопроса. Это часть контракта: клиент
     * показывает его как метку и не переводит.
     */
    public static final String NON_HEALTH_TAG = "Вопрос не про здоровье";

    /** Медицинский ответ: исходный текст модели, тега нет. */
    public static HelperAdviceDto health(String answer) {
        return new HelperAdviceDto(answer, TOPIC_HEALTH, null);
    }

    /** Немедицинский ответ: короткий текст и тег. */
    public static HelperAdviceDto nonHealth(String answer) {
        return new HelperAdviceDto(answer, TOPIC_NON_HEALTH, NON_HEALTH_TAG);
    }

    /** Тег для темы: {@code null} у медицинского вопроса. */
    public static String tagFor(String topic) {
        return TOPIC_NON_HEALTH.equals(topic) ? NON_HEALTH_TAG : null;
    }
}
