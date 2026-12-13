package org.backend.exception;

/**
 * GigaChat не настроен (нет GIGACHAT_AUTH_KEY).
 *
 * Наследуется от {@link LlmException}, но обрабатывается отдельно: 503
 * с понятным текстом «GigaChat не настроен», без стека и без ключа в логе.
 */
public class LlmNotConfiguredException extends LlmException {

    public LlmNotConfiguredException(String message) {
        super(message);
    }
}
