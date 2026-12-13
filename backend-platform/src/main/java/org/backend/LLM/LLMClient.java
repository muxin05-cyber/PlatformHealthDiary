package org.backend.LLM;

/**
 * Клиент LLM.
 *
 * <p>Один метод ответа и один — имя модели: имя нужно витринам, которые
 * показывают, какой моделью собран разбор ({@code model} в
 * {@code POST /api/analytics/surveys/{id}/ai-analysis}), а не только текст
 * ответа.
 */
public interface LLMClient {

    String getResponse(String request);

    /**
     * Имя модели для ответа API. По умолчанию «unknown»: клиент, которому имя
     * не важно, не обязан его реализовывать.
     */
    default String modelName() {
        return "unknown";
    }
}
