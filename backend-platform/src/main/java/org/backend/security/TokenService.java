package org.backend.security;

import org.backend.model.Session;
import org.backend.repository.SessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * Выдача и проверка opaque Bearer-токенов (таблица users.sessions).
 *
 * Клиент получает токен только один раз — в ответе login/register;
 * в БД хранится его SHA-256 (users.sessions.token_hash, миграция 22).
 * Поэтому все обращения к таблице идут через {@link TokenHasher}:
 * ни выдача, ни проверка, ни отзыв не кладут сам токен в SQL.
 *
 * Срок жизни сессии настраивается свойством {@code app.auth.session-ttl-days}
 * (по умолчанию 30 дней — поведение до настройки не изменилось).
 * Пока токен не отозван и не истёк, он действует: поэтому выход из
 * приложения отзывает сессию явно, а «выход на всех устройствах» —
 * все сессии аккаунта разом.
 *
 * Токен не логируется ни на одном уровне: строка в логах равна
 * предъявленному паролю.
 */
@Service
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);

    /** Срок жизни сессии по умолчанию — как было до появления настройки. */
    static final long DEFAULT_TTL_DAYS = 30;

    /**
     * Верхняя граница настройки: больше года сессия не живёт.
     * Бессрочных сессий быть не должно — украденный токен иначе
     * не истекает никогда.
     */
    static final long MAX_TTL_DAYS = 365;

    private final SessionRepository sessionRepository;
    private final long ttlDays;
    private final SecureRandom random = new SecureRandom();

    public TokenService(
            SessionRepository sessionRepository,
            @Value("${app.auth.session-ttl-days:30}") long ttlDays
    ) {
        this.sessionRepository = sessionRepository;
        this.ttlDays = normalizeTtlDays(ttlDays);
    }

    /**
     * Приведение настройки TTL к безопасному значению.
     *
     * Опечатка в конфигурации не должна ни выдавать мгновенно
     * просроченные токены ({@code 0} или отрицательное число — вход
     * «сломался бы» без единой ошибки), ни делать сессии
     * бессрочными. Такие значения заменяются значением по умолчанию
     * или верхней границей, о чём пишется предупреждение без секретов.
     */
    static long normalizeTtlDays(long configured) {
        if (configured <= 0) {
            log.warn("app.auth.session-ttl-days = {} некорректно, использую {} дней",
                    configured, DEFAULT_TTL_DAYS);
            return DEFAULT_TTL_DAYS;
        }

        if (configured > MAX_TTL_DAYS) {
            log.warn("app.auth.session-ttl-days = {} больше предела, использую {} дней",
                    configured, MAX_TTL_DAYS);
            return MAX_TTL_DAYS;
        }

        return configured;
    }

    /** Действующий TTL в днях — для диагностики и тестов. */
    long ttlDays() {
        return ttlDays;
    }

    /**
     * Новая сессия. Возвращается исходный токен (base64url, 32 байта);
     * в БД уходит только {@code sha256Hex(token)}.
     */
    public String issue(UUID accountId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);

        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        Session session = new Session();
        session.setTokenHash(TokenHasher.sha256Hex(token));
        session.setAccountId(accountId);
        session.setCreatedAt(OffsetDateTime.now());
        session.setExpiresAt(OffsetDateTime.now().plusDays(ttlDays));
        sessionRepository.save(session);

        return token;
    }

    public Optional<UUID> resolveAccount(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }

        return sessionRepository.findById(TokenHasher.sha256Hex(token))
                .filter(session -> session.getExpiresAt().isAfter(OffsetDateTime.now()))
                .map(Session::getAccountId);
    }

    /**
     * Отзыв текущей сессии (выход из приложения).
     *
     * Удаляется ровно одна запись — та, чей токен предъявлен. Остальные
     * сессии аккаунта (другие устройства) остаются: выход на телефоне
     * не должен разлогинивать планшет. Для обратного поведения —
     * {@link #revokeAll(UUID)}.
     */
    public void revoke(String token) {
        if (token == null || token.isBlank()) {
            return;
        }

        sessionRepository.findById(TokenHasher.sha256Hex(token)).ifPresent(sessionRepository::delete);
    }

    /**
     * Отзыв всех сессий аккаунта — «выйти на всех устройствах».
     *
     * Один DELETE: предъявленный токен тоже входит в набор, поэтому
     * после вызова он недействителен, как и токены остальных устройств.
     * Повторный вызов безопасен: удаление пустого набора — не ошибка,
     * но повторить его тем же токеном уже нельзя (его больше нет,
     * фильтр ответит 401).
     *
     * @return сколько сессий отозвано
     */
    @Transactional
    public int revokeAll(UUID accountId) {
        if (accountId == null) {
            return 0;
        }

        int revoked = sessionRepository.deleteAllForAccount(accountId);

        log.info("Все серверные сессии аккаунта отозваны: {} шт.", revoked);

        return revoked;
    }
}
