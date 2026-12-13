package org.backend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Классификация вопроса Советчика: про здоровье или нет.
 *
 * <p>Проверяются три исхода ({@code HEALTH}, {@code NON_HEALTH},
 * {@code UNKNOWN}) и то, что примеры из задачи («сколько будет 2+2», шутка,
 * технический вопрос) действительно попадают в «не про здоровье», а
 * медицинские — в «про здоровье». {@code UNKNOWN} — не ошибка: такой вопрос
 * классифицирует модель одним запросом с JSON-контрактом.
 */
class QuestionTopicClassifierTest {

    @Test
    void arithmeticIsNonHealth() {
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH, QuestionTopicClassifier.classify("Сколько будет 2+2?"));
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH, QuestionTopicClassifier.classify("10 / 4 = ?"));
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH, QuestionTopicClassifier.classify("посчитай 7 x 8"));
    }

    @Test
    void jokeAndSmallTalkAreNonHealth() {
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH, QuestionTopicClassifier.classify("Расскажи анекдот"));
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH, QuestionTopicClassifier.classify("Привет! Как дела?"));
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH, QuestionTopicClassifier.classify("Кто ты?"));
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH, QuestionTopicClassifier.classify("Спасибо"));
    }

    @Test
    void technicalQuestionsAreNonHealth() {
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH,
                QuestionTopicClassifier.classify("Как настроить вайфай на ноутбуке?"));
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH,
                QuestionTopicClassifier.classify("Не компилируется код на python"));
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH,
                QuestionTopicClassifier.classify("Какая погода в Москве завтра?"));
    }

    @Test
    void medicalQuestionsAreHealth() {
        assertEquals(QuestionTopicClassifier.Topic.HEALTH,
                QuestionTopicClassifier.classify("Болит голова третий день, что делать?"));
        assertEquals(QuestionTopicClassifier.Topic.HEALTH,
                QuestionTopicClassifier.classify("Какие симптомы у гриппа?"));
        assertEquals(QuestionTopicClassifier.Topic.HEALTH,
                QuestionTopicClassifier.classify("Можно ли принимать антибиотики вместе с алкоголем?"));
        assertEquals(QuestionTopicClassifier.Topic.HEALTH,
                QuestionTopicClassifier.classify("Какой у меня был результат опроса про давление?"));
    }

    /**
     * Стем «боль» не должен ловить «больше»: иначе «как больше зарабатывать»
     * считался бы медицинским вопросом.
     */
    @Test
    void ambiguousStemsDoNotMatchOtherWords() {
        assertEquals(QuestionTopicClassifier.Topic.NON_HEALTH,
                QuestionTopicClassifier.classify("Как заработать больше денег?"));
    }

    /** Медицинское слово перевешивает бытовое: вопрос всё-таки про здоровье. */
    @Test
    void medicalWordWinsOverSingleEverydayWord() {
        assertEquals(QuestionTopicClassifier.Topic.HEALTH,
                QuestionTopicClassifier.classify("Работаю за компьютером, болит спина"));
    }

    /**
     * Сигналы есть у обеих сторон и их поровну — отдаём модели: эвристика не
     * должна угадывать.
     */
    @Test
    void conflictingSignalsAreUnknown() {
        assertEquals(QuestionTopicClassifier.Topic.UNKNOWN,
                QuestionTopicClassifier.classify("Анализ кода: болит ли компьютер"));
    }

    @Test
    void noSignalsIsUnknown() {
        assertEquals(QuestionTopicClassifier.Topic.UNKNOWN, QuestionTopicClassifier.classify("Что мне делать сегодня?"));
        assertEquals(QuestionTopicClassifier.Topic.UNKNOWN, QuestionTopicClassifier.classify("Расскажи что-нибудь"));
        assertEquals(QuestionTopicClassifier.Topic.UNKNOWN, QuestionTopicClassifier.classify(""));
        assertEquals(QuestionTopicClassifier.Topic.UNKNOWN, QuestionTopicClassifier.classify(null));
    }

    @Test
    void classificationIgnoresCaseAndYo() {
        assertEquals(QuestionTopicClassifier.Topic.HEALTH,
                QuestionTopicClassifier.classify("БОЛИТ ЖИВОТ, ТОШНИТ"));
        assertEquals(QuestionTopicClassifier.Topic.HEALTH,
                QuestionTopicClassifier.classify("Изжога после еды"));
    }

    @Test
    void isClearlyNonHealthIsDirectAnswer() {
        assertTrue(QuestionTopicClassifier.isClearlyNonHealth("Сколько будет 2+2?"));
        assertFalse(QuestionTopicClassifier.isClearlyNonHealth("Болит голова"));
        assertFalse(QuestionTopicClassifier.isClearlyNonHealth("Расскажи что-нибудь"));
    }
}
