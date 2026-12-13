package org.backend.service;

import org.backend.dto.ClinicianPatientDto;
import org.backend.repository.SurveyCardRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Поиск пациента в кабинете врача по blind index (§2.6 плана).
 *
 * <p>До §2.6 {@code ClinicianService.listPatients} расшифровывал имя, фамилию и
 * почту всех пациентов и фильтровал строки в памяти. После §2.6 запрос с
 * поиском идёт индексом: сначала точное совпадение хэша
 * ({@code name_hash}/{@code surname_hash}/{@code email_hash}), и только строки
 * без хэша (backfill не выполнен, поле не расшифровалось) проходят прежний
 * перебор подстрокой. Тест фиксирует обе половины и границу между ними:
 *
 * <ul>
 *   <li>точное имя/фамилия/почта находятся по хэшу, без расшифровки всех строк;</li>
 *   <li>подстрока у строки с хэшем не совпадает — это ограничение HMAC, а не
 *       ошибка (в IT и в отчёте оно названо вслух);</li>
 *   <li>строка без хэша по-прежнему находится подстрокой — fallback работает;</li>
 *   <li>флаг {@code app.search.name-hash-enabled=false} возвращает прежнее
 *       поведение целиком;</li>
 *   <li>выдача не меняется: набор полей, порядок, пустой запрос, «без имени».</li>
 * </ul>
 *
 * <p>Без БД: {@link JdbcTemplate} — наследник, который отвечает на те же
 * условия SQL по строкам в памяти, поэтому проверяется именно то, что нельзя
 * увидеть в компиляторе: какой запрос ушёл и с какими параметрами.
 */
class ClinicianPatientSearchTest {

    private static final UUID ANNA_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID ANNA_MARIA_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
    private static final UUID BORIS_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000003");
    private static final UUID EMMA_ID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000004");

    /** Аккаунт врача для фильтра скрытых (миграция 30): скрытых в тесте нет. */
    private static final UUID CLINICIAN = UUID.fromString("cccccccc-0000-0000-0000-000000000001");

    private static final String ANNA_EMAIL = "anna@example.ru";

    private final CryptoService crypto = mock(CryptoService.class);
    private final NameHasher hasher = new NameHasher(crypto);

    private FakeJdbc jdbc;

    @BeforeEach
    void setUp() {
        /*
         * «Сквозное» шифрование и предсказуемый HMAC: в строках теста лежит
         * открытый текст, а хэш — "h:" + нормализованное значение. Это то же
         * правило, по которому работает настоящий NameHasher (нормализация),
         * но без ключа и без БД.
         */
        when(crypto.encrypt(anyString())).thenAnswer(call -> call.getArgument(0));
        when(crypto.decryptOrNull(anyString())).thenAnswer(call -> call.getArgument(0));
        when(crypto.emailHash(anyString())).thenAnswer(call -> "h:" + call.getArgument(0));

        jdbc = new FakeJdbc(List.of(
                new Fixture(ANNA_ID, "Анна", "Петрова", ANNA_EMAIL,
                        hasher.hashOrNull("Анна"), hasher.hashOrNull("Петрова"),
                        hasher.hashOrNull(ANNA_EMAIL)),
                new Fixture(ANNA_MARIA_ID, "Анна Мария", "Сидорова", "anna.maria@example.ru",
                        hasher.hashOrNull("Анна Мария"), hasher.hashOrNull("Сидорова"),
                        hasher.hashOrNull("anna.maria@example.ru")),
                // blind index не заполнен: миграция есть, backfill ещё нет
                new Fixture(BORIS_ID, "Борис", "Егоров", "boris@example.ru", null, null, null),
                // имя и фамилия пусты, но почта в индексе: строка попадает и в
                // поиск по хэшу, и в fallback — в выдаче она должна быть одна
                new Fixture(EMMA_ID, null, null, "emma@example.ru", null, null,
                        hasher.hashOrNull("emma@example.ru"))
        ));
    }

    // ── Точный поиск по хэшу ────────────────────────────────────────

    /** Точное имя находится по {@code name_hash}; параметр — один хэш трижды. */
    @Test
    void exactNameIsFoundByHash() {
        List<ClinicianPatientDto> patients = service(true).listPatients(CLINICIAN, "Анна");

        assertEquals(List.of(ANNA_ID), ids(patients));
        assertTrue(jdbc.hashSql.contains("u.name_hash = ?"), jdbc.hashSql);
        assertEquals(List.of("h:анна", "h:анна", "h:анна"), List.of(jdbc.hashArgs));
    }

    /** Регистр и пробелы в запросе нормализуются так же, как при записи. */
    @Test
    void nameSearchIgnoresCaseAndExtraSpaces() {
        assertEquals(List.of(ANNA_MARIA_ID),
                ids(service(true).listPatients(CLINICIAN, "  анна   МАРИЯ ")));
    }

    /** Точная фамилия находится по {@code surname_hash}. */
    @Test
    void exactSurnameIsFoundByHash() {
        assertEquals(List.of(ANNA_ID), ids(service(true).listPatients(CLINICIAN, "петрова")));
    }

    /** Точная почта находится по существующему {@code email_hash} (миграция 18). */
    @Test
    void exactEmailIsFoundByHash() {
        assertEquals(List.of(ANNA_ID), ids(service(true).listPatients(CLINICIAN, ANNA_EMAIL)));
    }

    /**
     * Ограничение HMAC: подстрока не совпадает. «Анн» не находит «Анна» —
     * это цена индексного поиска, и она зафиксирована тестом.
     */
    @Test
    void substringOfHashedNameIsNotFound() {
        assertEquals(List.of(), ids(service(true).listPatients(CLINICIAN, "Анн")));
    }

    // ── Fallback для строк без хэша ─────────────────────────────────

    /** Строка без blind index по-прежнему находится прежней подстрокой. */
    @Test
    void unhashedRowFallsBackToSubstringScan() {
        List<ClinicianPatientDto> patients = service(true).listPatients(CLINICIAN, "бор");

        assertEquals(List.of(BORIS_ID), ids(patients));
        assertEquals("Борис Егоров", patients.get(0).displayName());
        assertTrue(jdbc.sawUnhashedQuery, "fallback обязан искать строки без хэша");
    }

    /**
     * Строка с пустым именем и заполненной почтой приходит из обоих запросов
     * (хэш совпал с email_hash, а имя/фамилия без хэша). В выдаче — одна строка.
     */
    @Test
    void rowFoundByHashAndFallbackIsNotDuplicated() {
        assertEquals(1, service(true).listPatients(CLINICIAN, "emma@example.ru").size());
    }

    /** Пустой запрос — все пациенты, как до §2.6, в прежнем порядке. */
    @Test
    void blankQueryReturnsAllPatientsInSameOrder() {
        List<ClinicianPatientDto> patients = service(true).listPatients(CLINICIAN, "");

        assertEquals(4, patients.size());
        assertEquals(List.of("emma@example.ru", "Анна Мария Сидорова", "Анна Петрова", "Борис Егоров"),
                patients.stream().map(ClinicianPatientDto::displayName).toList());
    }

    // ── Аварийный выключатель ───────────────────────────────────────

    /** Флаг выключен — прежний перебор подстрокой, хэши не используются. */
    @Test
    void flagOffRestoresSubstringScan() {
        List<ClinicianPatientDto> patients = service(false).listPatients(CLINICIAN, "Анн");

        assertEquals(List.of(ANNA_MARIA_ID, ANNA_ID), ids(patients));
        assertFalse(jdbc.lastSql.contains("u.name_hash"), "хэши не должны участвовать");
    }

    // ── Вспомогательное ────────────────────────────────────────────

    private ClinicianService service(boolean nameHashEnabled) {
        return new ClinicianService(
                jdbc,
                crypto,
                mock(SurveyService.class),
                mock(SurveyInstanceGenerator.class),
                mock(AssignmentService.class),
                new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, Clock.fixed(
                        Instant.parse("2026-11-04T09:00:00Z"), ZoneOffset.UTC)),
                mock(ClinicianSurveyGrants.class),
                mock(ProfileService.class),
                mock(SurveyCardRepository.class),
                hasher,
                mock(ClinicianPatientLinks.class),
                nameHashEnabled
        );
    }

    private static List<UUID> ids(List<ClinicianPatientDto> patients) {
        return patients.stream().map(ClinicianPatientDto::patientId).toList();
    }

    /** Строка {@code users.accounts + users.users + links} в памяти. */
    private record Fixture(
            UUID patientId,
            String name,
            String surname,
            String email,
            String nameHash,
            String surnameHash,
            String emailHash
    ) {

        ResultSet resultSet() {
            try {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getObject("patient_id", UUID.class)).thenReturn(patientId);
                when(rs.getObject("account_id", UUID.class)).thenReturn(patientId);
                when(rs.getString("name")).thenReturn(name);
                when(rs.getString("surname")).thenReturn(surname);
                when(rs.getString("email")).thenReturn(email);
                when(rs.getInt("completed")).thenReturn(0);
                when(rs.getInt("total")).thenReturn(0);
                when(rs.getObject("last_activity", OffsetDateTime.class)).thenReturn(null);
                when(rs.getString("last_survey_title")).thenReturn(null);
                when(rs.getString("last_survey_status")).thenReturn(null);
                return rs;
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * JdbcTemplate с двумя условиями реального SQL: {@code u.name_hash = ?}
     * (точный поиск) и {@code u.name_hash IS NULL} (fallback). Остальные
     * условия (роли, отключённые аккаунты) в тесте считаются выполненными.
     */
    private static final class FakeJdbc extends JdbcTemplate {

        private final List<Fixture> fixtures;

        String lastSql = "";
        String hashSql = "";
        Object[] hashArgs = new Object[0];
        boolean sawUnhashedQuery;

        FakeJdbc(List<Fixture> fixtures) {
            this.fixtures = fixtures;
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper) {
            lastSql = sql;

            /*
             * Условие без параметров — либо «все пациенты» (пустой запрос),
             * либо fallback «строки без хэша»: отличаем по тексту SQL, как и
             * настоящая база.
             */
            if (sql.contains("u.name_hash IS NULL")) {
                sawUnhashedQuery = true;

                return mapAll(fixtures.stream()
                        .filter(fixture -> fixture.nameHash() == null && fixture.surnameHash() == null)
                        .toList(), rowMapper);
            }

            return mapAll(fixtures, rowMapper);
        }

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            lastSql = sql;

            /*
             * Скрытые пациенты (миграция 30): отдельный запрос набора id.
             * В этом тесте скрытых нет — набор пуст, выдача прежняя.
             */
            if (sql.contains("clinician_hidden_patients")) {
                return List.of();
            }

            if (sql.contains("u.name_hash = ?")) {
                hashSql = sql;
                hashArgs = args;

                String hash = (String) args[0];

                return mapAll(fixtures.stream()
                        .filter(fixture -> hash.equals(fixture.nameHash())
                                || hash.equals(fixture.surnameHash())
                                || hash.equals(fixture.emailHash()))
                        .toList(), rowMapper);
            }

            if (sql.contains("u.name_hash IS NULL")) {
                sawUnhashedQuery = true;

                return mapAll(fixtures.stream()
                        .filter(fixture -> fixture.nameHash() == null && fixture.surnameHash() == null)
                        .toList(), rowMapper);
            }

            throw new IllegalStateException("Неожиданный запрос с параметрами: " + sql);
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType) {
            if (!sql.contains("EXISTS")) {
                throw new IllegalStateException("Неожиданный запрос: " + sql);
            }

            boolean anyUnhashed = fixtures.stream()
                    .anyMatch(fixture -> fixture.nameHash() == null && fixture.surnameHash() == null);

            return requiredType.cast(anyUnhashed);
        }

        private static <T> List<T> mapAll(List<Fixture> rows, RowMapper<T> rowMapper) {
            List<T> mapped = new ArrayList<>();

            for (int i = 0; i < rows.size(); i++) {
                try {
                    mapped.add(rowMapper.mapRow(rows.get(i).resultSet(), i));
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            }

            return mapped;
        }
    }
}
