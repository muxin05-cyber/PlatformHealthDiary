package org.backend.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Одноразовая перешифровка данных текущим ключом (для ротации).
 *
 * Запуск: APP_CRYPTO_REENCRYPT=true (или app.crypto.reencrypt=true).
 * Идемпотентен: значения, уже зашифрованные текущим ключом, пропускаются,
 * поэтому повторный запуск не меняет ни одной строки. Значения, которые
 * не расшифровываются ни одним ключом (мусор, ключ ещё не добавлен в
 * APP_CRYPTO_PREVIOUS_KEYS), тоже пропускаются с предупреждением: после
 * перехода CryptoService на строгую расшифровку (аудит F-14) их нельзя
 * зашифровать повторно — иначе значение было бы зашифровано дважды.
 * После успешной перешифровки предыдущие ключи можно убрать из
 * APP_CRYPTO_PREVIOUS_KEYS.
 */
@Component
public class CryptoReencryptRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(CryptoReencryptRunner.class);

    private record Target(String table, String pk, String column) {
    }

    private static final List<Target> TARGETS = List.of(
            new Target("users.users", "id", "name"),
            new Target("users.users", "id", "surname"),
            new Target("users.accounts", "id", "email"),
            new Target("users.patient_profiles", "patient_id", "age"),
            new Target("users.patient_profiles", "patient_id", "place_of_inhabit"),
            new Target("users.patient_profiles", "patient_id", "allergies"),
            new Target("users.patient_profiles", "patient_id", "health_notes"),
            new Target("users.patient_profiles", "patient_id", "photo_base64"),
            new Target("users.patient_diseases", "id", "disease"),
            new Target("users.patient_medications", "id", "name"),
            new Target("users.patient_medications", "id", "dosage"),
            new Target("users.patient_medications", "id", "frequency"),
            new Target("surveys.answers", "id", "value_text"),
            new Target("helper.messages", "id", "text")
    );

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final boolean enabled;

    public CryptoReencryptRunner(
            JdbcTemplate jdbc,
            CryptoService crypto,
            @Value("${app.crypto.reencrypt:false}") boolean enabled
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.enabled = enabled;
    }

    @Override
    public void run(String... args) {
        if (!enabled) {
            return;
        }

        String currentPrefix = crypto.currentKeyId() + ":";
        int total = 0;

        for (Target target : TARGETS) {
            total += reencrypt(target, currentPrefix);
        }

        log.info("Re-encryption finished: {} values use key {}", total, crypto.currentKeyId());
    }

    private int reencrypt(Target target, String currentPrefix) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT " + target.pk() + " AS pk, " + target.column() + " AS val FROM "
                        + target.table() + " WHERE " + target.column() + " IS NOT NULL"
        );

        int updated = 0;

        for (Map<String, Object> row : rows) {
            String value = (String) row.get("val");
            if (value == null) {
                continue;
            }

            if (isEncryptedWith(value, currentPrefix)) {
                /*
                 * Уже текущий ключ: перешифровывать нечего, повторный
                 * запуск не должен менять ни одной строки. Повреждённое
                 * значение при этом не исправить — только сообщаем в лог.
                 */
                if (crypto.decrypt(value) == null) {
                    log.warn(
                            "Значение {}.{} помечено текущим ключом, но не расшифровывается — пропущено",
                            target.table(), target.column()
                    );
                }
                continue;
            }

            String decrypted = crypto.decrypt(value);
            if (decrypted == null) {
                log.warn(
                        "Значение {}.{} не расшифровывается ни одним ключом — пропущено",
                        target.table(), target.column()
                );
                continue;
            }

            jdbc.update(
                    "UPDATE " + target.table() + " SET " + target.column()
                            + " = ? WHERE " + target.pk() + " = ?",
                    crypto.encrypt(decrypted),
                    row.get("pk")
            );
            updated++;
        }

        if (updated > 0) {
            log.info("Re-encrypted {} rows in {}.{}", updated, target.table(), target.column());
        }
        return updated;
    }

    /**
     * Значение уже зашифровано текущим ключом.
     *
     * Проверка по префиксу: именно она делает повторный запуск
     * идемпотентным (идемпотентность не должна зависеть от того,
     * расшифровалось ли значение конкретного ключа).
     */
    static boolean isEncryptedWith(String value, String currentPrefix) {
        return value != null && value.startsWith(currentPrefix);
    }
}
