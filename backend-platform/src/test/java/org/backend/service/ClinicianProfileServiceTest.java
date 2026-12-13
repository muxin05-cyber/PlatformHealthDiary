package org.backend.service;

import org.backend.dto.DoctorProfileDto;
import org.backend.exception.ApiException;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Профиль врача (v194): пустой профиль, расшифровка при чтении,
 * шифрование при записи и частичный PUT.
 *
 * Тест без Spring и без БД: {@link JdbcTemplate} — mock, строки собираются
 * настоящим {@link RowMapper}'ом сервиса поверх mock-{@link ResultSet}.
 * Так проверяется то, чего не видно в компиляторе: порядок параметров
 * INSERT (account_id первым), шифрование каждого текстового поля и то, что
 * отсутствующее в запросе поле не затирает сохранённое.
 */
class ClinicianProfileServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CryptoService crypto = mock(CryptoService.class);

    private final ClinicianProfileService service = new ClinicianProfileService(jdbc, crypto);

    @BeforeEach
    void cipher() {
        when(crypto.encrypt(anyString())).thenAnswer(call -> "enc:" + call.getArgument(0));
        when(crypto.decryptOrNull(anyString())).thenAnswer(call -> {
            String value = call.getArgument(0);
            return value == null ? null : value.replaceFirst("^enc:", "");
        });
    }

    // ── GET ─────────────────────────────────────────────────────────

    /** Пустой профиль — не 404: все поля пустые, версия 0. */
    @Test
    void emptyProfileHasEmptyFieldsAndZeroVersion() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<DoctorProfileDto>>any(), any()))
                .thenReturn(List.of());

        DoctorProfileDto profile = service.getProfile(ACCOUNT);

        assertEquals("", profile.getFirstName());
        assertEquals("", profile.getLastName());
        assertEquals("", profile.getPhoto());
        assertEquals(0L, profile.getUpdatedAt());
    }

    /** Чтение расшифровывает все текстовые поля и отдаёт версию строки. */
    @Test
    void getProfileDecryptsTextFieldAndVersion() {
        OffsetDateTime saved = OffsetDateTime.parse("2026-10-30T15:00:00Z");
        List<Object> params = new ArrayList<>();

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<DoctorProfileDto>>any(), any()))
                .thenAnswer(call -> {
                    params.add(call.getArgument(2));
                    RowMapper<?> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(profileRow(saved), 0));
                });

        DoctorProfileDto profile = service.getProfile(ACCOUNT);

        assertEquals(ACCOUNT, params.get(0), "В SQL уходит аккаунт из токена");
        assertEquals("Анна", profile.getFirstName());
        assertEquals("Петрова", profile.getLastName());
        assertEquals("Кардиолог", profile.getProfession());
        assertEquals("Заведующая", profile.getPosition());
        assertEquals("Клиника №1", profile.getWorkplace());
        assertEquals("Москва", profile.getCity());
        assertEquals("anna@clinic.ru", profile.getEmail());
        assertEquals("+7 900 000-00-00", profile.getPhone());
        assertEquals("О практике", profile.getBio());
        assertEquals("data:image/png;base64,AAA", profile.getPhoto());
        assertEquals(saved.toInstant().toEpochMilli(), profile.getUpdatedAt());
    }

    // ── PUT ─────────────────────────────────────────────────────────

    /** Первый PUT: все поля шифруются, account_id — первый параметр. */
    @Test
    void firstPutEncryptsEveryField() {
        List<Object> args = new ArrayList<>();

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<DoctorProfileDto>>any(), any()))
                .thenReturn(List.of());
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> {
                    // args[0] — SQL, args[1..12] — account_id и одиннадцать полей.
                    for (int i = 1; i <= 12; i++) {
                        args.add(call.getArgument(i));
                    }
                    return 1;
                });

        DoctorProfileDto dto = new DoctorProfileDto();
        dto.setFirstName(" Анна ");
        dto.setLastName("Петрова");
        dto.setProfession("Кардиолог");
        dto.setPosition("Заведующая");
        dto.setWorkplace("Клиника №1");
        dto.setCity("Москва");
        dto.setEmail("anna@clinic.ru");
        dto.setPhone("+7 900 000-00-00");
        dto.setBio("О практике");
        dto.setPhoto("data:image/png;base64,AAA");

        DoctorProfileDto saved = service.putProfile(ACCOUNT, dto);

        assertEquals(ACCOUNT, args.get(0));
        assertEquals("enc:Анна", args.get(1), "Пробелы обрезаны, текст зашифрован");
        assertEquals("enc:Петрова", args.get(2));
        assertEquals("enc:Кардиолог", args.get(3));
        assertEquals("enc:Заведующая", args.get(4));
        assertEquals("enc:Клиника №1", args.get(5));
        assertEquals("enc:Москва", args.get(6));
        assertEquals("enc:anna@clinic.ru", args.get(7));
        assertEquals("enc:+7 900 000-00-00", args.get(8));
        assertEquals("enc:О практике", args.get(9));
        assertEquals("enc:data:image/png;base64,AAA", args.get(10), "Фото тоже шифруется");
        assertTrue(args.get(11) instanceof OffsetDateTime, "updated_at пишется версией");

        assertEquals("Анна", saved.getFirstName(), "Ответ — расшифрованный профиль");
        assertEquals("data:image/png;base64,AAA", saved.getPhoto());
        assertTrue(saved.getUpdatedAt() > 0L);
    }

    /**
     * Частичный PUT: прислали только имя — остальное не стирается, пустая
     * строка очищает поле, а фото, сохранённое раньше, остаётся.
     */
    @Test
    void partialPutKeepsMissingFieldsAndClearsEmptyOnes() {
        List<Object> args = new ArrayList<>();
        OffsetDateTime previous = OffsetDateTime.parse("2026-10-30T15:00:00Z");

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<DoctorProfileDto>>any(), any()))
                .thenAnswer(call -> {
                    RowMapper<?> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(profileRow(previous), 0));
                });
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> {
                    // args[0] — SQL, args[1..12] — account_id и одиннадцать полей.
                    for (int i = 1; i <= 12; i++) {
                        args.add(call.getArgument(i));
                    }
                    return 1;
                });

        DoctorProfileDto dto = new DoctorProfileDto();
        dto.setFirstName("Анна-Мария");
        dto.setBio(""); // явная очистка
        // остальные поля не пришли — null

        DoctorProfileDto saved = service.putProfile(ACCOUNT, dto);

        assertEquals("enc:Анна-Мария", args.get(1));
        assertEquals("enc:Петрова", args.get(2), "Фамилия не пришла — осталась прежней");
        assertEquals("enc:Кардиолог", args.get(3));
        assertNull(args.get(9), "Пустая строка очищает «о себе»");
        assertEquals("enc:data:image/png;base64,AAA", args.get(10), "Фото не потеряно");
        assertTrue(saved.getUpdatedAt() > previous.toInstant().toEpochMilli(), "Версия строго растёт");
        assertEquals("", saved.getBio());
    }

    /** Пустое тело PUT — 400, а не NPE и не пустой профиль. */
    @Test
    void nullDtoIsBadRequest() {
        var error = org.junit.jupiter.api.Assertions.assertThrows(
                ApiException.class,
                () -> service.putProfile(ACCOUNT, null)
        );

        assertEquals(400, error.status().value());
        org.mockito.Mockito.verifyNoInteractions(jdbc);
    }

    /**
     * Версия профиля строго возрастает, даже если сохранили дважды подряд
     * (в одну миллисекунду): предыдущая версия читается из строки, поэтому
     * вторая запись получает previous + 1.
     */
    @Test
    void versionIsStrictlyIncreasing() {
        java.util.concurrent.atomic.AtomicReference<OffsetDateTime> stored =
                new java.util.concurrent.atomic.AtomicReference<>();

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<DoctorProfileDto>>any(), any()))
                .thenAnswer(call -> {
                    OffsetDateTime saved = stored.get();
                    if (saved == null) {
                        return List.of();
                    }
                    RowMapper<?> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(profileRow(saved), 0));
                });
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> {
                    stored.set(call.getArgument(12));
                    return 1;
                });

        DoctorProfileDto dto = new DoctorProfileDto();
        dto.setFirstName("Анна");

        long first = service.putProfile(ACCOUNT, dto).getUpdatedAt();
        long second = service.putProfile(ACCOUNT, dto).getUpdatedAt();

        assertTrue(second > first, "Вторая версия больше первой");
    }

    /** Строка профиля: все поля — шифротекст с префиксом enc:. */
    private static ResultSet profileRow(OffsetDateTime updatedAt) {
        ResultSet rs = mock(ResultSet.class);

        try {
            when(rs.getString("first_name_encrypted")).thenReturn("enc:Анна");
            when(rs.getString("last_name_encrypted")).thenReturn("enc:Петрова");
            when(rs.getString("profession_encrypted")).thenReturn("enc:Кардиолог");
            when(rs.getString("position_encrypted")).thenReturn("enc:Заведующая");
            when(rs.getString("workplace_encrypted")).thenReturn("enc:Клиника №1");
            when(rs.getString("city_encrypted")).thenReturn("enc:Москва");
            when(rs.getString("email_encrypted")).thenReturn("enc:anna@clinic.ru");
            when(rs.getString("phone_encrypted")).thenReturn("enc:+7 900 000-00-00");
            when(rs.getString("bio_encrypted")).thenReturn("enc:О практике");
            when(rs.getString("photo_encrypted")).thenReturn("enc:data:image/png;base64,AAA");
            when(rs.getObject("updated_at", OffsetDateTime.class)).thenReturn(updatedAt);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        return rs;
    }
}
