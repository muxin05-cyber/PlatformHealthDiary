package org.backend.LLM;

import org.backend.exception.LlmNotConfiguredException;

/**
 * Заглушка LLM-клиента, когда GigaChat не настроен (нет GIGACHAT_AUTH_KEY).
 *
 * Нужна, чтобы приложение стартовало без ключа: остальные функции работают,
 * а Советчик честно отвечает 503 «GigaChat не настроен» вместо 500 и без
 * попытки уйти в сеть с пустым ключом.
 */
public class NotConfiguredLlmClient implements LLMClient {

    @Override
    public String getResponse(String request) {
        throw new LlmNotConfiguredException(
                "GigaChat не настроен: задайте переменную окружения GIGACHAT_AUTH_KEY "
                        + "и перезапустите сервис"
        );
    }
}
