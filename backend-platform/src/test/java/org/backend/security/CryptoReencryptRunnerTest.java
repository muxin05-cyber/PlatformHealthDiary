package org.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Перешифровка при ротации ключа: идемпотентность и безопасный пропуск.
 *
 * После перехода CryptoService на строгую расшифровку (аудит F-14)
 * значение, которое не расшифровалось, нельзя отправлять в encrypt:
 * раньше оно возвращалось «как есть» и шифровалось второй раз. Тест
 * держит три правила: старое значение перешифровывается текущим ключом,
 * повторный запуск не меняет данные, нечитаемое значение не трогается.
 *
 * JdbcTemplate заменён наследником: тест не требует живой БД.
 */
class CryptoReencryptRunnerTest {

    private static final Pattern SELECT = Pattern.compile(
            "SELECT .*? AS pk, (\\w+) AS val FROM ([\\w.]+)"
    );

    private static final Pattern UPDATE = Pattern.compile(
            "UPDATE ([\\w.]+) SET (\\w+) = \\?"
    );

    private static String keyBase64(int from) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < 32; i++) {
            bytes[i] = (byte) (from + i);
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static CryptoService crypto(String current, String previous) {
        return new CryptoService(
                new EnvKeyProvider(current, previous, previous.isEmpty() ? current : previous, new MockEnvironment())
        );
    }

    @Test
    void reencryptsPreviousKeyAndSecondRunChangesNothing() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);

        String oldValue = crypto(keyA, "").encrypt("Иван");
        FakeJdbc jdbc = new FakeJdbc();
        jdbc.values.put("users.users.name", oldValue);

        CryptoService cryptoB = crypto(keyB, keyA);
        CryptoReencryptRunner runner = new CryptoReencryptRunner(jdbc, cryptoB, true);

        runner.run();

        assertEquals(1, jdbc.updateCount);
        String migrated = jdbc.values.get("users.users.name");
        assertTrue(migrated.startsWith(cryptoB.currentKeyId() + ":"), migrated);
        assertEquals("Иван", cryptoB.decrypt(migrated));

        // Вторая ротация уже нечего делать: строка не меняется.
        runner.run();

        assertEquals(1, jdbc.updateCount, "Повторный запуск не должен писать в БД");
        assertEquals(migrated, jdbc.values.get("users.users.name"));
    }

    @Test
    void skipsValueThatNoKeyDecrypts() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);

        FakeJdbc jdbc = new FakeJdbc();
        jdbc.values.put("users.users.name", "просто текст, а не шифротекст");

        new CryptoReencryptRunner(jdbc, crypto(keyB, keyA), true).run();

        assertEquals(0, jdbc.updateCount, "Нечитаемое значение нельзя шифровать повторно");
        assertEquals("просто текст, а не шифротекст", jdbc.values.get("users.users.name"));
    }

    @Test
    void skipsValueAlreadyEncryptedWithCurrentKey() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);

        CryptoService cryptoB = crypto(keyB, keyA);
        String current = cryptoB.encrypt("уже текущий ключ");

        FakeJdbc jdbc = new FakeJdbc();
        jdbc.values.put("users.users.name", current);

        new CryptoReencryptRunner(jdbc, cryptoB, true).run();

        assertEquals(0, jdbc.updateCount);
        assertEquals(current, jdbc.values.get("users.users.name"));
    }

    @Test
    void disabledRunnerDoesNothing() {
        FakeJdbc jdbc = new FakeJdbc();
        jdbc.values.put("users.users.name", "просто текст");

        new CryptoReencryptRunner(jdbc, crypto(keyBase64(1), ""), false).run();

        assertEquals(0, jdbc.updateCount);
    }

    /**
     * Замена JdbcTemplate: одна колонка (`table.column`) с одним значением.
     * UPDATE записывает новое значение туда же, то есть имитирует БД.
     */
    private static final class FakeJdbc extends JdbcTemplate {

        final Map<String, String> values = new LinkedHashMap<>();
        int updateCount = 0;

        @Override
        public List<Map<String, Object>> queryForList(String sql) {
            String key = key(SELECT, sql);
            if (key == null) {
                return List.of();
            }

            String value = values.get(key);
            if (value == null) {
                return List.of();
            }

            Map<String, Object> row = new HashMap<>();
            row.put("pk", "row-1");
            row.put("val", value);
            return List.of(row);
        }

        @Override
        public int update(String sql, Object... args) {
            String key = key(UPDATE, sql);
            if (key == null) {
                throw new IllegalStateException("Неожиданный UPDATE: " + sql);
            }

            values.put(key, (String) args[0]);
            updateCount++;
            return 1;
        }

        /** "table.column" из запроса или null, если шаблон не подошёл. */
        private static String key(Pattern pattern, String sql) {
            Matcher matcher = pattern.matcher(sql);
            if (!matcher.find()) {
                return null;
            }

            return pattern == SELECT
                    ? matcher.group(2) + "." + matcher.group(1)
                    : matcher.group(1) + "." + matcher.group(2);
        }
    }
}
