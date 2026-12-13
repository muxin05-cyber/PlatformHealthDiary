package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.springframework.stereotype.Component;

/**
 * Пределы payload конструктора (аудит P1-2).
 *
 * <p>Выделено из {@link ConstructorSurveyService} при распиле сервиса по
 * ответственностям ({@code docs/backend-refactor-plan.md}, §2.8). Раньше JSON
 * на 8 МБ принимался целиком: 300 вопросов давали 1200 INSERT, картинка на
 * 6 МБ сохранялась в media и оставалась base64 в definition. Пределы выбраны
 * с большим запасом относительно реальных опросов (десятки вопросов, картинки
 * до сотен КБ), но не дают одному запросу занять сервер: 500 вопросов ×
 * 50 вариантов — уже 25 000 строк, а не 1 200.
 *
 * <p>Проверка вызывается в {@code createDraft} и {@code saveDraft} <b>до</b>
 * любых INSERT/UPDATE, поэтому отказ не оставляет опрос полузаписанным
 * (в saveDraft иначе уже успели бы обновиться строки шаблона и версии).
 * Картинки проверяются отдельно в {@link SurveyMediaService#attachImage},
 * потому что их размер виден только после декодирования base64.
 *
 * <p><b>Поведение не меняется:</b> порядок проверок, коды и тексты ошибок
 * перенесены из сервиса дословно — они часть контракта клиента.
 */
@Component
public class SurveyPayloadValidator {

    static final int MAX_SECTIONS = 50;
    static final int MAX_QUESTIONS = 500;
    static final int MAX_OPTIONS_PER_QUESTION = 50;
    static final int MAX_QUESTION_TEXT_LENGTH = 4000;
    static final int MAX_DESCRIPTION_LENGTH = 10_000;

    private final SurveyDefinitionCodec codec;

    public SurveyPayloadValidator(SurveyDefinitionCodec codec) {
        this.codec = codec;
    }

    /**
     * Проверка размеров payload до записи в БД: разделы, вопросы, варианты,
     * длины текстов. Порядок прежний: описание опроса → разделы → вопросы →
     * тексты и варианты каждого вопроса.
     */
    public void validatePayload(ObjectNode survey) {
        ObjectNode meta = codec.metaOf(survey);

        requireTextLength(codec.str(meta, "description"), MAX_DESCRIPTION_LENGTH, "описания опроса");

        JsonNode sections = survey.path("sections");
        if (sections.isArray() && sections.size() > MAX_SECTIONS) {
            throw tooMany("разделов", sections.size(), MAX_SECTIONS);
        }

        JsonNode questions = survey.path("questions");
        if (!questions.isArray()) {
            return;
        }

        if (questions.size() > MAX_QUESTIONS) {
            throw tooMany("вопросов", questions.size(), MAX_QUESTIONS);
        }

        int index = 0;

        for (JsonNode question : questions) {
            index++;

            requireTextLength(codec.str(question, "text"), MAX_QUESTION_TEXT_LENGTH,
                    "текста вопроса №" + index);
            requireTextLength(codec.str(question, "description"), MAX_DESCRIPTION_LENGTH,
                    "описания вопроса №" + index);
            requireTextLength(codec.str(question, "instruction"), MAX_DESCRIPTION_LENGTH,
                    "пояснения к вопросу №" + index);

            JsonNode options = question.path("options");
            if (options.isArray() && options.size() > MAX_OPTIONS_PER_QUESTION) {
                throw tooMany("вариантов ответа у вопроса №" + index,
                        options.size(), MAX_OPTIONS_PER_QUESTION);
            }
        }

        /*
         * v255: тип и значение порога повтора у вопросов
         * (repeatThresholdMode / repeatThreshold). Проверка отдельным проходом:
         * это правило повторных прохождений, а не предел размера payload, и
         * живёт оно рядом с остальными настройками повторов
         * (SurveyRepeatSettings). Некорректное значение — 400 до записи в БД.
         */
        SurveyRepeatSettings.validateQuestionThresholds(survey);

        /*
         * v256: план таймлайна адаптивного опроса (meta.repeatPlan, модель —
         * RepeatPlan). Проверяются пересечения блоков, диапазоны дней,
         * допустимые kind/include/пороги и ссылки на существующие вопросы —
         * 400 с понятным текстом до любых INSERT/UPDATE, чтобы отказ не
         * оставлял опрос полузаписанным. Определения без плана проверку не
         * проходят вовсе: поведение сохранения не меняется.
         */
        RepeatPlan.validate(survey);
    }

    /** 400 «Слишком много …»: предел и фактическое число в тексте ответа. */
    private static ApiException tooMany(String what, int actual, int max) {
        return ApiErrors.badRequest(
                "Слишком много " + what + ": " + actual + ", предел " + max
                        + ". Уменьшите опрос и повторите"
        );
    }

    /** 400 «Слишком длинный текст …»: предел и фактическая длина. */
    static void requireTextLength(String value, int max, String what) {
        if (value != null && value.length() > max) {
            throw ApiErrors.badRequest(
                    "Слишком длинный текст " + what + ": " + value.length()
                            + " знаков, предел " + max
            );
        }
    }
}
