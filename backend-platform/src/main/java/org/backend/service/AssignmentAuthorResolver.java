package org.backend.service;

import org.backend.dto.AssignedByDto;
import org.backend.security.CryptoService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Кто назначил опрос пациенту — для поля {@code assignedBy} в
 * {@code GET /api/surveys/mine} (пункт 4 карточки «Мои опросы»).
 *
 * <h2>Откуда берётся вид</h2>
 *
 * {@code surveys.survey_assignments.assigned_by_account_id} — просто аккаунт,
 * без признака «врач или пациент»: его одинаково пишут и кабинет
 * ({@link AssignmentService#assign}), и пациентские пути
 * ({@link AssignmentService#addPublic}, {@link AssignmentService#redeem},
 * {@link AssignmentService#assignOwnSurveyToSelf}). Отличить их можно только
 * по ролям аккаунта в {@code users.account_roles}:
 *
 * <ul>
 *   <li>есть роль кабинета (clinician / survey_architect / admin) —
 *       {@code clinician}: назначение сделал врач, даже если этот же аккаунт
 *       заодно пациент (демо-врач регистрируется пациентом);</li>
 *   <li>роль кабинета нет, но аккаунт существует — {@code patient}: опрос
 *       добавлен себе сам (поиск, «добавить себе», код доступа, публикация
 *       собственного закрытого опроса);</li>
 *   <li>{@code assigned_by_account_id = NULL} (старые/импортированные
 *       строки) — {@code system}.</li>
 * </ul>
 *
 * <h2>Откуда берётся подпись врача</h2>
 *
 * Фамилия и имя врача лежат только в {@code users.doctor_profiles} и
 * зашифрованы {@link CryptoService} (AES-GCM), поэтому поиск/сортировка по
 * ним в SQL невозможны — расшифровка идёт здесь, пачкой на все аккаунты
 * ленты одним запросом. Отчества в профиле нет, поэтому подпись —
 * «Фамилия И.». (один инициал). Цепочка отказов:
 * профиль без имени/фамилии → почта аккаунта ({@code users.accounts.email},
 * тоже зашифрована) → {@link AssignedByDto#CLINICIAN_FALLBACK}.
 *
 * <p>Наружу уходят только вид и подпись: идентификаторы аккаунтов, почта
 * (кроме случая «профиля нет») и прочие поля сюда не попадают — карточка
 * опроса не должна раскрывать контакты врача.
 */
@Component
public class AssignmentAuthorResolver {

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;

    public AssignmentAuthorResolver(JdbcTemplate jdbc, CryptoService crypto) {
        this.jdbc = jdbc;
        this.crypto = crypto;
    }

    /** Автор одного назначения; {@code null} и ненайденный аккаунт — «система». */
    public AssignedByDto resolve(UUID accountId) {
        return resolve(Collections.singletonList(accountId))
                .getOrDefault(accountId, AssignedByDto.system());
    }

    /**
     * Авторы пачкой: три запроса на всю ленту (роли, профили врачей, почты),
     * отсутствующие в результате ключи — «система».
     *
     * @param accountIds аккаунты из {@code assigned_by_account_id};
     *                   {@code null} в наборе — назначение без автора
     */
    public Map<UUID, AssignedByDto> resolve(Collection<UUID> accountIds) {

        Map<UUID, AssignedByDto> authors = new LinkedHashMap<>();

        if (accountIds == null) {
            return authors;
        }

        Set<UUID> ids = new LinkedHashSet<>();
        for (UUID id : accountIds) {
            if (id != null) {
                ids.add(id);
            }
        }

        if (ids.isEmpty()) {
            return authors;
        }

        Set<UUID> clinicians = cabinetAccounts(ids);
        Map<UUID, String[]> profiles = doctorProfiles(clinicians);
        Map<UUID, String> emails = accountEmails(ids);

        for (UUID id : ids) {
            if (!clinicians.contains(id)) {
                authors.put(id, AssignedByDto.patient());
                continue;
            }

            authors.put(id, AssignedByDto.clinician(clinicianDisplayName(
                    profiles.get(id),
                    emails.get(id)
            )));
        }

        return authors;
    }

    /**
     * «Фамилия И.О.»: фамилия + инициал имени. Отчества нет — инициал один.
     * Профиль пуст → почта → «Врач».
     */
    static String clinicianDisplayName(String[] profile, String email) {
        String lastName = profile == null ? null : trimToNull(profile[0]);
        String firstName = profile == null ? null : trimToNull(profile[1]);

        if (lastName != null) {
            return firstName == null
                    ? lastName
                    : lastName + " " + firstName.substring(0, 1).toUpperCase() + ".";
        }

        if (firstName != null) {
            return firstName;
        }

        return email == null || email.isBlank() ? AssignedByDto.CLINICIAN_FALLBACK : email;
    }

    /** Аккаунты с ролью кабинета — одним запросом. */
    private Set<UUID> cabinetAccounts(Collection<UUID> ids) {

        Set<UUID> accounts = new LinkedHashSet<>();

        jdbc.query("""
                        SELECT DISTINCT account_id
                          FROM users.account_roles
                         WHERE account_id IN (""" + placeholders(ids.size()) + """
                        )
                           AND role_code IN ('clinician', 'survey_architect', 'admin')
                        """,
                (rs) -> {
                    accounts.add(rs.getObject("account_id", UUID.class));
                },
                ids.toArray()
        );

        return accounts;
    }

    /**
     * Профили врачей пачкой: {@code [фамилия, имя]} уже расшифрованными.
     * Ключа нет в результате — профиля нет вовсе.
     */
    private Map<UUID, String[]> doctorProfiles(Collection<UUID> ids) {

        Map<UUID, String[]> profiles = new HashMap<>();

        if (ids.isEmpty()) {
            return profiles;
        }

        jdbc.query("""
                        SELECT account_id, last_name_encrypted, first_name_encrypted
                          FROM users.doctor_profiles
                         WHERE account_id IN (""" + placeholders(ids.size()) + """
                        )
                        """,
                (rs) -> {
                    profiles.put(rs.getObject("account_id", UUID.class), new String[]{
                            crypto.decryptOrNull(rs.getString("last_name_encrypted")),
                            crypto.decryptOrNull(rs.getString("first_name_encrypted"))
                    });
                },
                ids.toArray()
        );

        return profiles;
    }

    /** Почты аккаунтов (зашифрованы) — только как запасная подпись врача. */
    private Map<UUID, String> accountEmails(Collection<UUID> ids) {

        Map<UUID, String> emails = new HashMap<>();

        jdbc.query("""
                        SELECT id, email
                          FROM users.accounts
                         WHERE id IN (""" + placeholders(ids.size()) + """
                        )
                        """,
                (rs) -> {
                    String email = crypto.decryptOrNull(rs.getString("email"));
                    if (email != null && !email.isBlank()) {
                        emails.put(rs.getObject("id", UUID.class), email);
                    }
                },
                ids.toArray()
        );

        return emails;
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
