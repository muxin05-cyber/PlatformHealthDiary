package org.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Backfill blind index имени и фамилии (§2.6): идемпотентность и терпимость к
 * нечитаемым профилям.
 *
 * <p>Раннер обязан: заполнить {@code name_hash}/{@code surname_hash}
 * расшифрованных строк, ничего не менять во второй раз (иначе он бы писал в
 * базу на каждом старте), не падать на значении, которое не расшифровывается
 * ни одним ключом (например, зашифровано потерянным ключом), и не трогать базу
 * вовсе, если миграция 28 ещё не применена.
 *
 * <p>JdbcTemplate заменён наследником: живая БД тесту не нужна, а настоящий
 * {@link CryptoService} с отдельным ключом HMAC проверяет, что хэши считаются
 * тем же механизмом, что {@code email_hash}.
 */
class PatientNameHashRunnerTest {

    private static final UUID PATIENT =
            UUID.fromString("22222222-2222-2222-2222-222222222222");

    private static byte[] key(int from) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < 32; i++) {
            bytes[i] = (byte) (from + i);
        }
        return bytes;
    }

    private static CryptoService crypto() {
        return new CryptoService(new EnvKeyProvider(
                Base64.getEncoder().encodeToString(key(1)),
                "",
                Base64.getEncoder().encodeToString(key(33)),
                new MockEnvironment()
        ));
    }

    private final CryptoService crypto = crypto();
    private final NameHasher hasher = new NameHasher(crypto);

    private PatientNameHashRunner runner(FakeJdbc jdbc, boolean enabled) {
        return new PatientNameHashRunner(jdbc, crypto, hasher, enabled);
    }

    // ── Заполнение ─────────────────────────────────────────────────

    @Test
    void fillsHashesAndSecondRunChangesNothing() {
        FakeJdbc jdbc = new FakeJdbc();
        Map<String, Object> row = jdbc.add("Анна", "Петрова");
        row.put("name", crypto.encrypt("Анна"));
        row.put("surname", crypto.encrypt("Петрова"));

        runner(jdbc, true).run();

        assertEquals(1, jdbc.updateCount);
        assertEquals(hasher.hashOrNull("Анна"), row.get("name_hash"));
        assertEquals(hasher.hashOrNull("Петрова"), row.get("surname_hash"));

        // Повторный запуск не пишет в БД: строки с индексом уже не выбираются,
        // а те, что выбираются, не меняют значений.
        runner(jdbc, true).run();

        assertEquals(1, jdbc.updateCount, "Повторный запуск не должен писать в БД");
    }

    /** Пустая фамилия — NULL-хэш, а не хэш пустой строки. */
    @Test
    void emptySurnameHasNoHash() {
        FakeJdbc jdbc = new FakeJdbc();
        Map<String, Object> row = jdbc.add("Иван", null);
        row.put("name", crypto.encrypt("Иван"));
        row.put("surname", crypto.encrypt(""));

        runner(jdbc, true).run();

        assertEquals(hasher.hashOrNull("Иван"), row.get("name_hash"));
        assertNull(row.get("surname_hash"));

        // Строка с пустой фамилией выбирается и во второй раз (surname_hash
        // NULL), но обновлять нечего: значение уже соответствует.
        runner(jdbc, true).run();

        assertEquals(1, jdbc.updateCount);
    }

    // ── Нечитаемые данные ──────────────────────────────────────────

    /**
     * Имя, зашифрованное неизвестным ключом, не расшифровывается: раннер не
     * падает, name_hash остаётся NULL, а читаемая фамилия всё равно получает
     * хэш.
     */
    @Test
    void unreadableNameIsSkippedWithoutFailure() {
        FakeJdbc jdbc = new FakeJdbc();
        Map<String, Object> row = jdbc.add("Испорченное", null);
        row.put("name", "это не шифротекст CryptoService");
        row.put("surname", crypto.encrypt("Петрова"));

        runner(jdbc, true).run();

        assertNull(row.get("name_hash"));
        assertEquals(hasher.hashOrNull("Петрова"), row.get("surname_hash"));
    }

    /** Нечитаемы оба поля — обновлять нечего, раннер молча пропускает строку. */
    @Test
    void unreadableProfileIsSkippedEntirely() {
        FakeJdbc jdbc = new FakeJdbc();
        Map<String, Object> row = jdbc.add(null, null);
        row.put("name", "не шифротекст");
        row.put("surname", "тоже не шифротекст");

        runner(jdbc, true).run();

        assertEquals(0, jdbc.updateCount);
        assertNull(row.get("name_hash"));
        assertNull(row.get("surname_hash"));
    }

    /**
     * Нечитаемое имя не стирает уже посчитанный хэш: иначе одна строка с
     * потерянным ключом ломала бы рабочий индекс.
     */
    @Test
    void unreadableNameKeepsPreviouslyComputedHash() {
        FakeJdbc jdbc = new FakeJdbc();
        Map<String, Object> row = jdbc.add("Сохранённое", null);
        row.put("name", "не шифротекст");
        row.put("name_hash", "старый-хэш");
        row.put("surname", crypto.encrypt("Петрова"));

        runner(jdbc, true).run();

        assertEquals("старый-хэш", row.get("name_hash"));
        assertEquals(hasher.hashOrNull("Петрова"), row.get("surname_hash"));
    }

    // ── Выключение и отсутствие миграции ───────────────────────────

    @Test
    void disabledRunnerDoesNothing() {
        FakeJdbc jdbc = new FakeJdbc();
        Map<String, Object> row = jdbc.add("Анна", null);
        row.put("name", crypto.encrypt("Анна"));

        runner(jdbc, false).run();

        assertEquals(0, jdbc.updateCount);
        assertNull(row.get("name_hash"));
    }

    /** База без миграции 28: колонок нет — раннер не падает и не пишет. */
    @Test
    void missingColumnsAreNotAnError() {
        FakeJdbc jdbc = new FakeJdbc();
        jdbc.columns = 0;
        Map<String, Object> row = jdbc.add("Анна", null);
        row.put("name", crypto.encrypt("Анна"));

        runner(jdbc, true).run();

        assertEquals(0, jdbc.updateCount);
        assertNull(row.get("name_hash"));
    }

    // ── Замена JdbcTemplate ────────────────────────────────────────

    /**
     * Таблица {@code users.users} в памяти: SELECT отдаёт строки без хэшей
     * (как настоящий WHERE), UPDATE пишет хэши обратно в ту же строку, поэтому
     * второй прогон видит результат первого.
     */
    private static final class FakeJdbc extends JdbcTemplate {

        final List<Map<String, Object>> rows = new ArrayList<>();
        int updateCount = 0;
        int columns = 2;

        Map<String, Object> add(String name, String surname) {
            Map<String, Object> row = new HashMap<>();
            row.put("id", PATIENT);
            row.put("name", name);
            row.put("surname", surname);
            row.put("name_hash", null);
            row.put("surname_hash", null);
            rows.add(row);
            return row;
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType) {
            if (sql.contains("information_schema.columns")) {
                return requiredType.cast(columns);
            }
            throw new IllegalStateException("Неожиданный запрос: " + sql);
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql) {
            if (!sql.contains("FROM users.users")) {
                throw new IllegalStateException("Неожиданный запрос: " + sql);
            }
            return rows.stream()
                    .filter(row -> row.get("name_hash") == null || row.get("surname_hash") == null)
                    .toList();
        }

        @Override
        public int update(String sql, Object... args) {
            if (!sql.contains("UPDATE users.users")) {
                throw new IllegalStateException("Неожиданный UPDATE: " + sql);
            }

            String id = (String) args[2];
            Map<String, Object> row = rows.stream()
                    .filter(candidate -> id.equals(String.valueOf(candidate.get("id"))))
                    .findFirst()
                    .orElseThrow();

            row.put("name_hash", args[0]);
            row.put("surname_hash", args[1]);
            updateCount++;

            return 1;
        }
    }
}
