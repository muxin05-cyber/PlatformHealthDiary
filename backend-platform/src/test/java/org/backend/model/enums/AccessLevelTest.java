package org.backend.model.enums;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Два уровня доступа (v176).
 *
 * Проверяется то, что решает продуктовую модель: поддерживаются ровно два
 * уровня, «не задано» и мусор сводятся к закрытому (а не к публичному),
 * legacy-коды прежней четырёхуровневой модели распознаются отдельно (их
 * нормализует сервис: all → public, остальные → closed), коды доступа есть
 * только у закрытых опросов.
 */
class AccessLevelTest {

    @Test
    void twoSupportedLevelsInUiOrder() {
        assertEquals(List.of("public", "closed"), AccessLevel.codes());
        assertEquals(2, AccessLevel.values().length);
    }

    @Test
    void parseIgnoresCaseAndSpaces() {
        assertEquals(AccessLevel.PUBLIC, AccessLevel.parse(" PUBLIC ").orElseThrow());
        assertEquals(AccessLevel.CLOSED, AccessLevel.parse("Closed").orElseThrow());
    }

    /** Все значения прежней модели — legacy, а не поддерживаемый уровень. */
    @Test
    void parseRejectsLegacyUnknownAndNull() {
        assertTrue(AccessLevel.parse(null).isEmpty());
        assertTrue(AccessLevel.parse("").isEmpty());
        assertTrue(AccessLevel.parse("all").isEmpty());
        assertTrue(AccessLevel.parse("assigned").isEmpty());
        assertTrue(AccessLevel.parse("link").isEmpty());
        assertTrue(AccessLevel.parse("private").isEmpty());
        assertTrue(AccessLevel.parse("organization").isEmpty());
        assertTrue(AccessLevel.parse("groups").isEmpty());
        assertTrue(AccessLevel.parse("мусор").isEmpty());
    }

    /** Значение по умолчанию — закрытый: забытое поле не делает опрос публичным. */
    @Test
    void ofFallsBackToClosed() {
        assertEquals(AccessLevel.CLOSED, AccessLevel.DEFAULT);
        assertEquals(AccessLevel.CLOSED, AccessLevel.of(null));
        assertEquals(AccessLevel.CLOSED, AccessLevel.of("мусор"));
        assertEquals(AccessLevel.CLOSED, AccessLevel.of("all"));
        assertEquals(AccessLevel.CLOSED, AccessLevel.of("link"));
        assertEquals(AccessLevel.PUBLIC, AccessLevel.of("public"));
    }

    @Test
    void legacyCodesAreRecognizedAndSeparate() {
        assertTrue(AccessLevel.isLegacyCode("all"));
        assertTrue(AccessLevel.isLegacyCode(" ASSIGNED "));
        assertTrue(AccessLevel.isLegacyCode("link"));
        assertTrue(AccessLevel.isLegacyCode("private"));
        assertTrue(AccessLevel.isLegacyCode("organization"));
        assertTrue(AccessLevel.isLegacyCode("GROUPS"));

        assertFalse(AccessLevel.isLegacyCode("public"));
        assertFalse(AccessLevel.isLegacyCode("closed"));
        assertFalse(AccessLevel.isLegacyCode(null));
    }

    /** Каталог/поиск без кода — только публичные; коды и точный ID — только закрытые. */
    @Test
    void catalogCodesAndExactIdAreSingleLevelRules() {
        assertTrue(AccessLevel.PUBLIC.inCatalog());
        assertFalse(AccessLevel.CLOSED.inCatalog());

        assertTrue(AccessLevel.PUBLIC.selfAddable());
        assertFalse(AccessLevel.CLOSED.selfAddable());

        assertTrue(AccessLevel.CLOSED.allowsAccessCodes());
        assertFalse(AccessLevel.PUBLIC.allowsAccessCodes());

        assertTrue(AccessLevel.CLOSED.requiresExactIdToFind());
        assertFalse(AccessLevel.PUBLIC.requiresExactIdToFind());
    }

    /** Подписи совпадают с интерфейсом (тексты 403 ссылаются на них). */
    @Test
    void labelsMatchUi() {
        assertEquals("Публичный", AccessLevel.PUBLIC.label());
        assertEquals("Закрытый", AccessLevel.CLOSED.label());
    }
}
