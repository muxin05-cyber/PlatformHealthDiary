package org.backend.LLM.config;

import chat.giga.client.GigaChatClient;
import chat.giga.client.auth.AuthClient;
import chat.giga.client.auth.AuthClientBuilder.OAuthBuilder;
import chat.giga.model.Scope;
import org.backend.LLM.GigaChat;
import org.backend.LLM.LLMClient;
import org.backend.LLM.NotConfiguredLlmClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GigaChatConfig {

    private static final Logger log = LoggerFactory.getLogger(GigaChatConfig.class);

    /**
     * Ключ GigaChat: только из переменной окружения GIGACHAT_AUTH_KEY
     * (см. application.properties, аудит F-12). Значения по умолчанию нет,
     * и пустой ключ — нормальное состояние: dev, тестовые стенды, сборки
     * без Советчика.
     */
    @Value("${gigachat.auth-key:}")
    private String authKey;

    /**
     * Проверка TLS-сертификатов GigaChat. По умолчанию включена:
     * отключение (false) — только для локальной отладки.
     */
    @Value("${gigachat.verify-ssl-certs:true}")
    private boolean verifySslCerts;

    /**
     * Клиент LLM. Без ключа GigaChat клиент не создаётся вовсе: приложение
     * стартует (раньше пустой ключ давал невнятную ошибку при первом же
     * запросе), остальные функции работают, а Советчик отвечает 503
     * «GigaChat не настроен» — понятным текстом, без ключа в логе.
     */
    @Bean
    public LLMClient llmClient() {
        if (authKey == null || authKey.isBlank()) {
            log.warn("gigachat.auth-key не задан (GIGACHAT_AUTH_KEY) — Советчик отключён: "
                    + "POST /api/helper/advice ответит 503 «GigaChat не настроен». "
                    + "Остальные функции приложения работают.");
            return new NotConfiguredLlmClient();
        }

        return new GigaChat(buildClient(authKey));
    }

    private GigaChatClient buildClient(String key) {
        return GigaChatClient.builder()
                .verifySslCerts(verifySslCerts)
                .authClient(
                        AuthClient.builder()
                                .withOAuth(
                                        OAuthBuilder.builder()
                                                .scope(Scope.GIGACHAT_API_PERS)
                                                .authKey(key)
                                                .build()
                                )
                                .build()
                )
                .build();
    }
}
