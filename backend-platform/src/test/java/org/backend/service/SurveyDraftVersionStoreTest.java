package org.backend.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Версии черновика: поиск открытого черновика, создание следующей версии и
 * digest определения.
 *
 * Тест без Spring и без БД: JdbcTemplate — mock. Проверяются SQL и его
 * аргументы — версия следующая по {@code max(version_number) + 1}, а digest
 * считается функцией БД, как и раньше.
 */
class SurveyDraftVersionStoreTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID VERSION = UUID.fromString("55555555-5555-5555-5555-555555555555");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private final SurveyDraftVersionStore store = new SurveyDraftVersionStore(jdbc);

    /** Открытый черновик: последняя draft-версия шаблона. */
    @Test
    void findDraftVersionReturnsOpenDraft() {
        when(jdbc.query(
                contains("status = 'draft'"),
                ArgumentMatchers.<ResultSetExtractor<Optional<UUID>>>any(),
                eq(TEMPLATE)
        )).thenReturn(Optional.of(VERSION));

        assertEquals(Optional.of(VERSION), store.findDraftVersion(TEMPLATE));
    }

    /** Черновика нет — пусто: публикация ответит 409, новых строк не будет. */
    @Test
    void missingDraftIsEmpty() {
        when(jdbc.query(
                contains("status = 'draft'"),
                ArgumentMatchers.<ResultSetExtractor<Optional<UUID>>>any(),
                eq(TEMPLATE)
        )).thenReturn(Optional.empty());

        assertEquals(Optional.empty(), store.findDraftVersion(TEMPLATE));
    }

    /** Следующая версия — max + 1 по шаблону, статус draft, определение пустое. */
    @Test
    void createNextDraftUsesMaxVersionPlusOne() {
        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_versions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(VERSION);

        assertEquals(VERSION, store.createNextDraftVersion(TEMPLATE, ACCOUNT, "Опрос", "patient"));

        verify(jdbc).queryForObject(
                contains("coalesce(max(version_number), 0) + 1"),
                eq(UUID.class),
                eq(TEMPLATE), eq(TEMPLATE), eq("Опрос"), eq("patient"), eq(ACCOUNT)
        );
    }

    /** Digest пересчитывает функция БД — та же, что и раньше. */
    @Test
    void refreshDigestCallsDatabaseFunction() {
        store.refreshDigest(VERSION);

        verify(jdbc).queryForObject(
                eq("SELECT surveys.refresh_definition_digest(?)"),
                eq(String.class),
                eq(VERSION)
        );
    }
}
