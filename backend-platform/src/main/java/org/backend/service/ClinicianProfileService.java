package org.backend.service;

import org.backend.dto.DoctorProfileDto;
import org.backend.exception.ApiErrors;
import org.backend.security.CryptoService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Профиль врача: серверный источник правды для {@code creatorProfile}.
 *
 * Одна строка {@code users.doctor_profiles} на аккаунт. Все персональные
 * текстовые поля (ФИО, специальность, должность, клиника, город, почта,
 * телефон, «о себе») и фото шифруются прикладным ключом AES-256-GCM
 * ({@link CryptoService}) перед записью и расшифровываются при чтении —
 * как в {@link ProfileService} у пациента. Наружу открытый текст уходит
 * только в ответе API владельцу профиля.
 *
 * <h2>Пустой профиль</h2>
 *
 * {@code GET} без строки в БД не 404: кабинет должен открыться и на новом
 * аккаунте. Ответ — все поля пустыми строками и {@code updatedAt = 0};
 * клиент в этом случае показывает локальный кэш и отправляет его на
 * сервер первым сохранением (миграция localStorage → БД).
 *
 * <h2>PUT — частичный</h2>
 *
 * {@code null} в DTO — «поле не пришло, не менять», пустая строка —
 * «очистить». Поэтому старое фото, добавленное отдельным запросом, не
 * теряется, когда клиент сохраняет только текстовые поля. {@code updatedAt}
 * всегда строго возрастает (max(now, предыдущая + 1)), чтобы клиент мог
 * отличить свою запись от чужой.
 */
@Service
public class ClinicianProfileService {

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;

    public ClinicianProfileService(JdbcTemplate jdbc, CryptoService crypto) {
        this.jdbc = jdbc;
        this.crypto = crypto;
    }

    /** Текущий профиль врача; пустой (не 404), если строки ещё нет. */
    @Transactional(readOnly = true)
    public DoctorProfileDto getProfile(UUID accountId) {

        List<DoctorProfileDto> rows = jdbc.query("""
                        SELECT first_name_encrypted,
                               last_name_encrypted,
                               profession_encrypted,
                               position_encrypted,
                               workplace_encrypted,
                               city_encrypted,
                               email_encrypted,
                               phone_encrypted,
                               bio_encrypted,
                               photo_encrypted,
                               updated_at
                          FROM users.doctor_profiles
                         WHERE account_id = ?
                        """,
                (rs, rowNum) -> toDto(
                        crypto.decryptOrNull(rs.getString("first_name_encrypted")),
                        crypto.decryptOrNull(rs.getString("last_name_encrypted")),
                        crypto.decryptOrNull(rs.getString("profession_encrypted")),
                        crypto.decryptOrNull(rs.getString("position_encrypted")),
                        crypto.decryptOrNull(rs.getString("workplace_encrypted")),
                        crypto.decryptOrNull(rs.getString("city_encrypted")),
                        crypto.decryptOrNull(rs.getString("email_encrypted")),
                        crypto.decryptOrNull(rs.getString("phone_encrypted")),
                        crypto.decryptOrNull(rs.getString("bio_encrypted")),
                        crypto.decryptOrNull(rs.getString("photo_encrypted")),
                        rs.getObject("updated_at", OffsetDateTime.class)
                ),
                accountId
        );

        return rows.isEmpty() ? toDto(null, null, null, null, null, null, null, null, null, null, null) : rows.get(0);
    }

    /**
     * Создать или обновить профиль врача (upsert по {@code account_id}).
     *
     * @param dto поля профиля; {@code null} — «не менять», пустая строка —
     *            «очистить»
     * @return сохранённый профиль в том же виде, что отдаёт GET
     */
    @Transactional
    public DoctorProfileDto putProfile(UUID accountId, DoctorProfileDto dto) {

        if (dto == null) {
            throw ApiErrors.badRequest("Пустой профиль");
        }

        /*
         * Существующую строку читаем расшифрованной: частичный PUT должен
         * сохранить поля, которых в запросе не было. Строка одна на
         * аккаунт, поэтому «прочитать → слить → записать» в транзакции
         * достаточно; параллельные сохранения из двух вкладок решаются
         * правилом «последняя запись побеждает» (это личный профиль одного
         * врача, отдельной версии для If-Match не заводим).
         */
        DoctorProfileDto current = getProfile(accountId);

        String firstName = merge(dto.getFirstName(), current.getFirstName());
        String lastName = merge(dto.getLastName(), current.getLastName());
        String profession = merge(dto.getProfession(), current.getProfession());
        String position = merge(dto.getPosition(), current.getPosition());
        String workplace = merge(dto.getWorkplace(), current.getWorkplace());
        String city = merge(dto.getCity(), current.getCity());
        String email = merge(dto.getEmail(), current.getEmail());
        String phone = merge(dto.getPhone(), current.getPhone());
        String bio = merge(dto.getBio(), current.getBio());
        String photo = merge(dto.getPhoto(), current.getPhoto());

        long nextVersion = nextVersionMillis(current.getUpdatedAt());
        OffsetDateTime updatedAt = versionInstant(nextVersion);

        jdbc.update("""
                        INSERT INTO users.doctor_profiles (
                                account_id, first_name_encrypted, last_name_encrypted,
                                profession_encrypted, position_encrypted,
                                workplace_encrypted, city_encrypted,
                                email_encrypted, phone_encrypted, bio_encrypted,
                                photo_encrypted, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (account_id) DO UPDATE
                           SET first_name_encrypted = EXCLUDED.first_name_encrypted,
                               last_name_encrypted = EXCLUDED.last_name_encrypted,
                               profession_encrypted = EXCLUDED.profession_encrypted,
                               position_encrypted = EXCLUDED.position_encrypted,
                               workplace_encrypted = EXCLUDED.workplace_encrypted,
                               city_encrypted = EXCLUDED.city_encrypted,
                               email_encrypted = EXCLUDED.email_encrypted,
                               phone_encrypted = EXCLUDED.phone_encrypted,
                               bio_encrypted = EXCLUDED.bio_encrypted,
                               photo_encrypted = EXCLUDED.photo_encrypted,
                               updated_at = EXCLUDED.updated_at
                        """,
                accountId,
                encryptText(firstName),
                encryptText(lastName),
                encryptText(profession),
                encryptText(position),
                encryptText(workplace),
                encryptText(city),
                encryptText(email),
                encryptText(phone),
                encryptText(bio),
                encryptText(photo),
                updatedAt
        );

        return toDto(
                firstName, lastName, profession, position, workplace,
                city, email, phone, bio, photo, updatedAt
        );
    }

    /**
     * Слияние поля: {@code null} — оставить прежнее значение; строка —
     * обрезать пробелы, пустая строка означает очистку ({@code null} в БД).
     */
    private static String merge(String incoming, String current) {
        if (incoming == null) {
            return blankToNull(current);
        }
        return blankToNull(incoming.trim());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * Текст для БД: {@code null} (поле не задано) остаётся {@code null},
     * непустой текст шифруется. Открытый текст в БД не попадает.
     */
    private String encryptText(String value) {
        return value == null ? null : crypto.encrypt(value);
    }

    /**
     * Следующая версия: текущее время, но строго больше предыдущей и не
     * меньше 1 (0 означает «профиля нет»).
     */
    private static long nextVersionMillis(long previousVersion) {
        long now = Instant.now().toEpochMilli();
        return Math.max(now, Math.max(previousVersion + 1, 1L));
    }

    /** {@code updated_at} из epoch millis: чтение обратно даёт ту же версию. */
    private static OffsetDateTime versionInstant(long epochMillis) {
        return OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC);
    }

    /**
     * DTO профиля. Текстовые поля — пустая строка вместо {@code null}
     * (клиентская модель ждёт строку), {@code updatedAt = 0} для профиля,
     * которого ещё нет. {@code photo} пустая, если фото не загружали.
     */
    private static DoctorProfileDto toDto(
            String firstName,
            String lastName,
            String profession,
            String position,
            String workplace,
            String city,
            String email,
            String phone,
            String bio,
            String photo,
            OffsetDateTime updatedAt
    ) {
        DoctorProfileDto dto = new DoctorProfileDto();
        dto.setFirstName(orEmpty(firstName));
        dto.setLastName(orEmpty(lastName));
        dto.setProfession(orEmpty(profession));
        dto.setPosition(orEmpty(position));
        dto.setWorkplace(orEmpty(workplace));
        dto.setCity(orEmpty(city));
        dto.setEmail(orEmpty(email));
        dto.setPhone(orEmpty(phone));
        dto.setBio(orEmpty(bio));
        dto.setPhoto(orEmpty(photo));
        dto.setUpdatedAt(updatedAt == null ? 0L : updatedAt.toInstant().toEpochMilli());
        return dto;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }
}
