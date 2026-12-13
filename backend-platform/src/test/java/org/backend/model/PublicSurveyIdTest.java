package org.backend.model;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Публичный ID опроса (v176): первый — 111111, дальше последовательно,
 * 6 знаков; точный поиск принимает только полный номер.
 *
 * Подстрочный поиск по ID («111») не должен считаться ID-запросом: иначе
 * перебором находились бы чужие закрытые опросы.
 */
class PublicSurveyIdTest {

    @Test
    void firstIdIsSixOnes() {
        assertEquals(111111, PublicSurveyId.FIRST);
        assertEquals(6, PublicSurveyId.DIGITS);
    }

    @Test
    void exactQueryIsSixDigits() {
        assertEquals(Optional.of(111111), PublicSurveyId.parseExactQuery("111111"));
        assertEquals(Optional.of(111112), PublicSurveyId.parseExactQuery(" 111112 "));
        assertEquals(Optional.of(999999), PublicSurveyId.parseExactQuery("999999"));
    }

    /** После 999999 нумерация продолжается 7 знаками — их тоже ищем точным ID. */
    @Test
    void sevenDigitIdsAreAccepted() {
        assertEquals(Optional.of(1000000), PublicSurveyId.parseExactQuery("1000000"));
    }

    @Test
    void partialOrNonNumericQueryIsNotAnId() {
        assertTrue(PublicSurveyId.parseExactQuery("111").isEmpty());
        assertTrue(PublicSurveyId.parseExactQuery("11111").isEmpty());
        assertTrue(PublicSurveyId.parseExactQuery("11111111").isEmpty());
        assertTrue(PublicSurveyId.parseExactQuery("111111111").isEmpty());
        assertTrue(PublicSurveyId.parseExactQuery("11111a").isEmpty());
        assertTrue(PublicSurveyId.parseExactQuery("сон").isEmpty());
        assertTrue(PublicSurveyId.parseExactQuery("").isEmpty());
        assertTrue(PublicSurveyId.parseExactQuery(null).isEmpty());
    }

    @Test
    void formattedIdIsPaddedToSixDigits() {
        assertEquals("111111", PublicSurveyId.format(111111));
        assertEquals("1000000", PublicSurveyId.format(1000000));
        assertEquals("000042", PublicSurveyId.format(42));
    }
}
