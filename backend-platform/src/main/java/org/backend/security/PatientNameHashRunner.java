package org.backend.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Backfill blind index имени и фамилии (§2.6 плана).
 *
 * Миграция {@code 28_patient_name_hash.sql} создаёт
 * {@code users.users.name_hash} / {@code surname_hash} пустыми: HMAC считается
 * ключом {@code app.crypto.email-hash-key}, а ключа в SQL нет и быть не должно
 * (иначе он попал бы в репозиторий и в дамп базы). Поэтому строки заполняет
 * этот раннер — один раз при старте, как {@link CryptoReencryptRunner} при
 * ротации ключа.
 *
 * <p><b>Идемпотентен:</b> выбираются только строки, где хэш ещё {@code NULL},
 * и UPDATE выполняется лишь тогда, когда посчитанный хэш отличается от
 * сохранённого. Второй запуск не меняет ни одной строки, поэтому раннер можно
 * оставлять включённым на каждом старте (так новые строки, появившиеся в обход
 * сервисов, тоже получат индекс).
 *
 * <p><b>Не падает на нечитаемых профилях:</b> имя и фамилия — шифротекст, и
 * значение, зашифрованное неизвестным ключом (или не шифротекст вовсе),
 * расшифровке не поддаётся. Такая колонка пропускается (хэш остаётся
 * {@code NULL} или прежним), число пропусков пишется в лог; исключение тоже не
 * выходит наружу — приложение поднимается, а поиск просто продолжает работать
 * перебором расшифрованных строк ({@code ClinicianService}).
 *
 * <p><b>Выключается</b> флагом {@code app.search.name-hash-backfill=false}
 * ({@code APP_SEARCH_NAME_HASH_BACKFILL}); он же пригодится, если нужно
 * стартовать без записи в базу.
 */
@Component
public class PatientNameHashRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(PatientNameHashRunner.class);

    /**
     * Обе колонки миграции 28 должны быть на месте. Считаем их наличие, а не
     * падаем: приложение обязано стартовать и на базе без миграции — просто без
     * blind index (поиск пойдёт перебором).
     */
    private static final String COLUMNS_PRESENT = """
            SELECT count(*)
              FROM information_schema.columns
             WHERE table_schema = 'users'
               AND table_name = 'users'
               AND column_name IN ('name_hash', 'surname_hash')
            """;

    /** Только строки без индекса: имя и фамилия — шифротекст, SQL его не прочитает. */
    private static final String SELECT_MISSING = """
            SELECT id,
                   name,
                   surname,
                   name_hash,
                   surname_hash
              FROM users.users
             WHERE name_hash IS NULL
                OR surname_hash IS NULL
             ORDER BY id
            """;

    /**
     * {@code id = ?::uuid}: идентификатор передаётся строкой. Так не зависим от
     * того, умеет ли драйвер подставлять {@code java.util.UUID} в
     * {@code setObject} без явного типа.
     */
    private static final String UPDATE_HASHES = """
            UPDATE users.users
               SET name_hash = ?,
                   surname_hash = ?
             WHERE id = ?::uuid
            """;

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final NameHasher hasher;
    private final boolean enabled;

    public PatientNameHashRunner(
            JdbcTemplate jdbc,
            CryptoService crypto,
            NameHasher hasher,
            @Value("${app.search.name-hash-backfill:true}") boolean enabled
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.hasher = hasher;
        this.enabled = enabled;
    }

    @Override
    public void run(String... args) {
        if (!enabled) {
            log.info("Backfill blind index имени выключен (app.search.name-hash-backfill=false)");
            return;
        }

        try {
            if (!columnsPresent()) {
                log.warn(
                        "Колонки users.users.name_hash/surname_hash не найдены: поиск пациентов "
                                + "по имени идёт перебором расшифрованных строк. Примените "
                                + "db/migrations/28_patient_name_hash.sql (или db/schema_current.sql "
                                + "на пустой базе)."
                );
                return;
            }

            Backfill result = backfill();

            log.info(
                    "Blind index имени: проверено {} строк, обновлено {}, из них name_hash — {}, "
                            + "surname_hash — {}, пропущено (нечитаемое имя/фамилия) — {}",
                    result.checked(),
                    result.updated(),
                    result.nameHashes(),
                    result.surnameHashes(),
                    result.skipped()
            );
        } catch (RuntimeException e) {
            /*
             * Backfill — оптимизация, а не условие работы: поиск умеет
             * перебирать расшифрованные строки. Поэтому сбой базы в раннере
             * не должен ронять старт приложения.
             */
            log.warn("Backfill blind index имени не выполнен: {}", e.getMessage(), e);
        }
    }

    private boolean columnsPresent() {
        Integer found = jdbc.queryForObject(COLUMNS_PRESENT, Integer.class);

        return found != null && found == 2;
    }

    /**
     * Заполняет хэши там, где их нет или где они не соответствуют значению.
     *
     * @return счётчики для лога: сколько строк просмотрено, сколько обновлено,
     *         сколько из них получило name_hash и surname_hash, сколько
     *         колонок оказалось нечитаемым шифротекстом
     */
    private Backfill backfill() {
        List<Map<String, Object>> rows = jdbc.queryForList(SELECT_MISSING);

        int updated = 0;
        int nameHashes = 0;
        int surnameHashes = 0;
        int skipped = 0;

        for (Map<String, Object> row : rows) {
            String storedNameHash = (String) row.get("name_hash");
            String storedSurnameHash = (String) row.get("surname_hash");

            String name = crypto.decryptOrNull((String) row.get("name"));
            String surname = crypto.decryptOrNull((String) row.get("surname"));

            /*
             * Не расшифровалось — колонку не трогаем: прежний хэш (если он
             * был) остаётся, NULL-хэш не выдумываем. Иначе раннер «потерял» бы
             * рабочий индекс из-за одного неподходящего ключа.
             */
            String nextNameHash = name == null ? storedNameHash : hasher.hashOrNull(name);
            String nextSurnameHash = surname == null ? storedSurnameHash : hasher.hashOrNull(surname);

            if (name == null || surname == null) {
                skipped++;
            }

            boolean nameChanged = !Objects.equals(nextNameHash, storedNameHash);
            boolean surnameChanged = !Objects.equals(nextSurnameHash, storedSurnameHash);

            if (!nameChanged && !surnameChanged) {
                continue;
            }

            jdbc.update(UPDATE_HASHES, nextNameHash, nextSurnameHash, String.valueOf(row.get("id")));

            updated++;

            if (nameChanged) {
                nameHashes++;
            }
            if (surnameChanged) {
                surnameHashes++;
            }
        }

        return new Backfill(rows.size(), updated, nameHashes, surnameHashes, skipped);
    }

    /** Счётчики одного прогона backfill (см. лог). */
    private record Backfill(int checked, int updated, int nameHashes, int surnameHashes, int skipped) {
    }
}
