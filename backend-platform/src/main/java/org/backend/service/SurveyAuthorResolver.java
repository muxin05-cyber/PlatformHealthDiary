package org.backend.service;

import org.backend.security.CryptoService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Имя автора опроса для карточек поиска и «Моих опросов».
 *
 * В БД имя и фамилия пользователя зашифрованы (AES-GCM, ключ приложения),
 * поэтому искать по автору и показывать его можно только в Java: SQL по
 * зашифрованному тексту не сработает. Здесь — один запрос на пачку
 * аккаунтов и расшифровка через {@link CryptoService}.
 *
 * Наружу отдаётся только имя и фамилия. Почта, идентификаторы и прочее не
 * попадают даже в лог: карточка опроса не должна раскрывать контакты врача
 * или пациента.
 *
 * Если у аккаунта нет связи с пациентом (шаблон импортирован или владелец
 * удалён — {@code created_by_account_id} тогда NULL) или расшифровать имя
 * не удалось, возвращается {@link #FALLBACK} — «HealthDiary». Пустая строка
 * в интерфейсе выглядела бы как ошибка.
 */
@Component
public class SurveyAuthorResolver {

    /** Подпись, когда автора нет или он неизвестен. */
    public static final String FALLBACK = "HealthDiary";

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;

    public SurveyAuthorResolver(JdbcTemplate jdbc, CryptoService crypto) {
        this.jdbc = jdbc;
        this.crypto = crypto;
    }

    /** Имя автора по аккаунту; {@link #FALLBACK}, если аккаунта или имени нет. */
    public String displayName(UUID accountId) {
        if (accountId == null) {
            return FALLBACK;
        }

        return displayName(accountId, loadNames(List.of(accountId)));
    }

    /**
     * Пачка: имена авторов для набора аккаунтов одним запросом.
     * Отсутствующие в результате ключи не попадают в map — вызывающий
     * подставляет {@link #FALLBACK}.
     */
    public Map<UUID, String> displayNames(Collection<UUID> accountIds) {

        List<UUID> ids = new ArrayList<>();
        for (UUID id : accountIds) {
            if (id != null && !ids.contains(id)) {
                ids.add(id);
            }
        }

        Map<UUID, String> names = new LinkedHashMap<>();

        if (ids.isEmpty()) {
            return names;
        }

        Map<UUID, String> raw = loadNames(ids);

        for (UUID id : ids) {
            String name = displayName(id, raw);
            if (!FALLBACK.equals(name)) {
                names.put(id, name);
            }
        }

        return names;
    }

    /** Имя из строки «имя + фамилия», уже расшифрованное. */
    private String displayName(UUID accountId, Map<UUID, String> raw) {
        if (accountId == null) {
            return FALLBACK;
        }

        String name = raw.get(accountId);

        return name == null || name.isBlank() ? FALLBACK : name;
    }

    /**
     * Одна выборка на пачку: имя и фамилия пациента, привязанного к аккаунту
     * (первая связь по времени; у аккаунта она обычно одна).
     */
    private Map<UUID, String> loadNames(List<UUID> accountIds) {

        String placeholders = String.join(",", Collections.nCopies(accountIds.size(), "?"));

        List<Map.Entry<UUID, String>> rows = jdbc.query("""
                        SELECT a.id AS account_id, u.name, u.surname
                          FROM users.accounts a
                          JOIN users.account_patient_links l ON l.account_id = a.id
                          JOIN users.users u ON u.id = l.patient_id
                         WHERE a.id IN (""" + placeholders + """
                        )
                         ORDER BY a.id, l.created_at
                        """,
                (rs, rowNum) -> {
                    String name = crypto.decryptOrNull(rs.getString("name"));
                    String surname = crypto.decryptOrNull(rs.getString("surname"));
                    String display = ((name == null ? "" : name) + " "
                            + (surname == null ? "" : surname)).trim();

                    return Map.entry(rs.getObject("account_id", UUID.class), display);
                },
                accountIds.toArray()
        );

        Map<UUID, String> names = new LinkedHashMap<>();
        for (Map.Entry<UUID, String> row : rows) {
            names.putIfAbsent(row.getKey(), row.getValue());
        }

        return names;
    }
}
