package org.backend.service;

import org.backend.LLM.LLMClient;
import org.springframework.stereotype.Service;

/**
 * Единственная точка вызова LLM из сервисов.
 *
 * <p>Промпт передаётся одной строкой: {@link LLMClient} шлёт его одним
 * пользовательским сообщением, поэтому «системная инструкция» в проекте —
 * блок в начале промпта, а не отдельная роль сообщения (так работал
 * Советчик до этого и так же строится промпт ИИ-разбора опроса).
 *
 * <p>{@link #modelName()} — для поля {@code model} в ответе
 * {@code SurveyAiAnalysisDto}: имя модели сообщает клиент LLM, а не
 * сервис, чтобы не держать второе место, где модель захардкожена.
 */
@Service
public class LLMService {

    private final LLMClient llmClient;

    public LLMService(LLMClient llmClient) {
        this.llmClient = llmClient;
    }

    public String chatToLLM(String prompt) {
        return llmClient.getResponse(prompt);
    }

    /** Имя модели, которой отвечает клиент ({@code GigaChat} или заглушка). */
    public String modelName() {
        return llmClient.modelName();
    }
}
