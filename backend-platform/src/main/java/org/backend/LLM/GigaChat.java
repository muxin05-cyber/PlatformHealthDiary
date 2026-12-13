package org.backend.LLM;

import chat.giga.client.GigaChatClient;
import chat.giga.model.completion.ChatMessage;
import chat.giga.model.completion.ChatMessageRole;
import chat.giga.model.completion.CompletionRequest;
import chat.giga.model.completion.CompletionResponse;
import org.backend.exception.LlmException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Клиент GigaChat. Создаётся в {@link org.backend.LLM.config.GigaChatConfig}
 * только при заданном ключе (GIGACHAT_AUTH_KEY); без ключа вместо него
 * подставляется {@link NotConfiguredLlmClient}.
 */
public class GigaChat implements LLMClient {

    private static final Logger log = LoggerFactory.getLogger(GigaChat.class);

    /** Имя модели в запросе и в поле {@code model} ответа API. */
    public static final String MODEL_NAME = "GigaChat";

    private final GigaChatClient client;

    public GigaChat(GigaChatClient client) {
        this.client = client;
    }

    @Override
    public String modelName() {
        return MODEL_NAME;
    }

    @Override
    public String getResponse(String request) {
        if (request == null || request.isBlank()) {
            throw new LlmException("Пустой запрос к LLM");
        }

        CompletionRequest completionRequest = CompletionRequest.builder()
                .model(MODEL_NAME)
                .messages(List.of(
                        ChatMessage.builder()
                                .content(request)
                                .role(ChatMessageRole.USER)
                                .build()
                ))
                .build();

        try {
            CompletionResponse response = client.completions(completionRequest);

            if (response == null) {
                throw new LlmException("GigaChat вернул null");
            }

            if (response.choices() == null || response.choices().isEmpty()) {
                throw new LlmException("GigaChat вернул пустой список вариантов ответа");
            }

            String content = response.choices().get(0).message().content();

            if (content == null || content.isBlank()) {
                throw new LlmException("GigaChat вернул пустой ответ");
            }

            return content;

        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            log.error("Ошибка запроса к GigaChat", e);
            throw new LlmException("Ошибка GigaChat: " + e.getMessage(), e);
        }
    }
}