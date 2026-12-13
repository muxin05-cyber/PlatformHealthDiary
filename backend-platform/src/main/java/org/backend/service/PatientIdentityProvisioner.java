package org.backend.service;

import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Пациентская «половина» аккаунта: строка {@code users.users} и связь
 * «аккаунт → пациент» в {@code users.account_patient_links}.
 *
 * <p>Мобильный клиент работает только с пациентской стороной: прохождения,
 * ответы, статистика и Советчик привязаны к {@code users.users.id}, а сам
 * клиент везде передаёт {@code accountId}. Связь между ними разрешает
 * {@link PatientResolver}.
 *
 * <p>Регистрация пациента ({@link AuthService#register}) создаёт такую пару
 * сразу. Но аккаунт с ролью кабинета ({@code clinician},
 * {@code survey_architect}, {@code admin}) мог появиться и без неё: например,
 * врач зарегистрирован на сайте, а роль ему выдали SQL-ом, или аккаунт
 * заведён администратором. Тогда пациентские запросы падали: {@code GET
 * /api/profile} отвечал {@code 404} («Профиль не найден»), а назначение
 * опроса и сообщение Советчика упирались в внешний ключ на несуществующую
 * строку {@code users.users} — то есть врач не мог пройти опрос и видел
 * ошибку вместо пациента.
 *
 * <p>Поэтому вход в общий API (мобильное приложение и сайт — один логин)
 * гарантирует, что у аккаунта есть свой пациентский профиль: он может быть
 * пациентом сам у себя. Правила:
 *
 * <ul>
 *   <li>связь уже есть — ничего не пишем и возвращаем существующего
 *       пациента: свои прохождения, собранные до входа, остаются на месте;</li>
 *   <li>связи нет, но строка {@code users.users} с id аккаунта уже есть
 *       (старые данные, где {@code patientId == accountId}) — только
 *       добавляем связь, данные по-прежнему видны;</li>
 *   <li>нет ни связи, ни строки — создаём строку пациента ровно так же, как
 *       при обычной регистрации пациента: имя из профиля врача (если он
 *       есть) или пустое, фамилия пустая, blind index имени, затем связь
 *       {@code 'self'}.</li>
 * </ul>
 *
 * <p><b>Что метод намеренно не делает.</b> Он не трогает
 * {@code users.doctor_profiles} (кабинет специалиста остаётся как был), не
 * выдаёт роль {@code patient} и не читает и не меняет чужие данные: и
 * запись, и все последующие выборки ограничены собственным
 * {@code accountId}. Права кабинета по-прежнему определяет
 * {@link ClinicianAccess}, а не пациентский профиль.
 */
@Component
public class PatientIdentityProvisioner {

    private static final Logger log = LoggerFactory.getLogger(PatientIdentityProvisioner.class);

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final NameHasher nameHasher;

    public PatientIdentityProvisioner(
            JdbcTemplate jdbc,
            CryptoService crypto,
            NameHasher nameHasher
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.nameHasher = nameHasher;
    }

    /**
     * Гарантировать пациентский профиль аккаунта и вернуть его patientId.
     *
     * <p>Идемпотентно: повторный вызов для того же аккаунта ничего не пишет и
     * возвращает тот же идентификатор. Второй пациентский профиль на аккаунт
     * не создаётся никогда — иначе прохождения «переехали» бы на новую
     * строку и пользователь потерял бы свои данные на ровном месте.
     *
     * @param accountId аккаунт из токена (или только что проверенных
     *                  почты и пароля); {@code null} — вызывать нечего
     * @return patientId существующей или только что созданной связи
     */
    @Transactional
    public UUID ensureSelfPatientProfile(UUID accountId) {

        if (accountId == null) {
            return null;
        }

        UUID linked = firstLinkedPatient(accountId);

        if (linked != null) {
            return linked;
        }

        /*
         * Строка пациента могла существовать до появления связей (старые
         * данные жили с patientId == accountId, см. PatientResolver): такие
         * прохождения надо сохранить, а не завести рядом «пустого» второго
         * пациента.
         */
        boolean ownUserRow = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM users.users WHERE id = ?)",
                Boolean.class,
                accountId
        ));

        if (!ownUserRow) {
            insertUserRow(accountId);
        }

        jdbc.update("""
                        INSERT INTO users.account_patient_links
                            (account_id, patient_id, relationship_code)
                        VALUES (?, ?, 'self')
                        ON CONFLICT DO NOTHING
                        """,
                accountId,
                accountId
        );

        log.info("Аккаунт {} получил пациентский профиль {} (вход в мобильное приложение)",
                accountId, accountId);

        return accountId;
    }

    /** Пациент, уже связанный с аккаунтом; {@code null} — связи нет. */
    private UUID firstLinkedPatient(UUID accountId) {

        List<UUID> patientIds = jdbc.query(
                "SELECT patient_id FROM users.account_patient_links " +
                        "WHERE account_id = ? ORDER BY created_at LIMIT 1",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                accountId
        );

        return patientIds.isEmpty() ? null : patientIds.get(0);
    }

    /**
     * Строка {@code users.users} для аккаунта — те же поля, что заполняет
     * регистрация пациента: имя и фамилия в шифротексте, blind index имени
     * (регистрация тоже оставляет {@code surname_hash} пустым, пока фамилия
     * не известна).
     *
     * <p>{@code ON CONFLICT (id) DO NOTHING} — страховка от гонки двух
     * первых входов с разных устройств: вторая вставка ничего не меняет.
     */
    private void insertUserRow(UUID accountId) {

        String displayName = selfDisplayName(accountId);

        jdbc.update("""
                        INSERT INTO users.users (id, name, surname, name_hash, surname_hash)
                        VALUES (?, ?, ?, ?, NULL)
                        ON CONFLICT (id) DO NOTHING
                        """,
                accountId,
                crypto.encrypt(displayName),
                crypto.encrypt(""),
                nameHasher.hashOrNull(displayName)
        );
    }

    /**
     * Имя для нового пациента: профиль врача ({@code users.doctor_profiles}),
     * если он заполнен. У обычного пациента профиля врача нет — имя остаётся
     * пустым, и его заполнит экран профиля (как при регистрации, где до
     * сохранения профиля у пациента тоже только имя из формы).
     */
    private String selfDisplayName(UUID accountId) {

        List<String> names = jdbc.query(
                "SELECT first_name_encrypted, last_name_encrypted " +
                        "FROM users.doctor_profiles WHERE account_id = ?",
                (rs, rowNum) -> {
                    String first = crypto.decryptOrNull(rs.getString("first_name_encrypted"));
                    String last = crypto.decryptOrNull(rs.getString("last_name_encrypted"));

                    return ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
                },
                accountId
        );

        return names.isEmpty() ? "" : names.get(0);
    }
}
