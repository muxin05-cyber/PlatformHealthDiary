package com.example.healthdiary.feature.survey.domain

import com.example.healthdiary.feature.surveys.domain.SurveyFormatting

/**
 * Прогресс прохождения: «отвечено N из M» (v289).
 *
 * <h2>Зачем отдельная модель</h2>
 *
 * До этой правки прогресс незавершённого прохождения жил **только** в
 * черновиках ответов (`answer_drafts`) и нигде не сводился к числу:
 * строка кэша `surveys` хранила `questions_answered`, но её писало
 * только завершение (`finishSurvey`). Пока пациент проходил опрос и
 * останавливался, на устройстве «отвечено 0 из 8», хотя на платформе
 * (в кабинете врача и в вебе) прогресс уже виден — ответы-то набраны.
 * Отсюда и симптом: «прогресс прохождения пропал», и вернувшийся
 * пациент начинал счёт заново.
 *
 * Теперь прогресс — производная величина, которую считают из двух
 * источников:
 *  • **локально** — сколько ответов уже в черновиках на этом устройстве
 *    (они пишутся на каждое «Далее», переживают перезапуск и офлайн);
 *  • **с сервера** — `questions_answered` прохождения и число вопросов
 *    (`SurveyInstanceDto.questionsAnswered/Total`).
 *
 * Источники не складываются, а сравниваются: это один и тот же опрос, и
 * сумма дала бы «10 из 8» после синхронизации. Меньшее значение —
 * неполная картина (черновики стёрты при завершении, сервер ещё не
 * получил ответы), поэтому берётся большее.
 *
 * Модель чистая (без Android и базы), поэтому правила проверяются
 * юнит-тестами (`SurveyProgressTest`).
 *
 * @param answered сколько вопросов отвечено (0…[total])
 * @param total сколько вопросов в этом прохождении; 0 — неизвестно
 */
data class SurveyProgress(
    val answered: Int,
    val total: Int
) {

    /** Хотя бы один ответ получен: опрос начат. */
    val isStarted: Boolean get() = answered > 0

    /** Отвечено всё: прохождение доведено до конца. */
    val isComplete: Boolean get() = total > 0 && answered >= total

    /** «5 из 8» — короткая форма для подписи рядом с полосой. */
    val shortLabel: String
        get() = if (total <= 0) {
            "$answered"
        } else {
            "$answered из $total"
        }

    /**
     * «Отвечено 5 из 8 вопросов» — факт вместо процента, как в
     * статистике (`fillFactLabel`). При неизвестном числе вопросов
     * подпись честно говорит об этом, а не показывает «0 из 0».
     */
    val label: String
        get() = if (total <= 0) {
            "Отвечено $answered"
        } else {
            "Отвечено $answered из $total " + SurveyFormatting.questionsWord(total)
        }

    companion object {

        /** Ничего не отвечено, число вопросов неизвестно. */
        val Empty = SurveyProgress(answered = 0, total = 0)
    }
}

/**
 * Свести прогресс из локальных черновиков и из ответа сервера.
 *
 * @param drafts черновики ответов прохождения (уже приведённые к
 *        текущему определению вопросов, см. `normalizedDrafts`)
 * @param totalInDefinition число вопросов в определении опроса —
 *        источник точнее серверного `questions_total`, который мог
 *        остаться от опубликованной версии
 * @param totalOnServer `questions_total` прохождения; 0 — сервер его не
 *        прислал
 * @param answeredOnServer `questions_answered` прохождения; 0 — старый
 *        сервер, кэш без поля или опрос ещё не отправлялся
 */
fun surveyProgress(
    drafts: Map<String, String>,
    totalInDefinition: Int,
    totalOnServer: Int,
    answeredOnServer: Int
): SurveyProgress {

    val total = when {
        totalInDefinition > 0 -> totalInDefinition
        totalOnServer > 0 -> totalOnServer
        else -> 0
    }

    /*
     * Черновиков может быть больше, чем вопросов: старый черновик
     * вопроса, которого в текущей версии опроса уже нет. Такие ответы
     * не отправляются (см. `normalizedDrafts`), поэтому в прогресс они
     * тоже не идут.
     */
    val answeredLocally = drafts.size

    val answered = maxOf(answeredLocally, answeredOnServer).coerceAtLeast(0)

    /*
     * «10 из 8» не бывает: сервер мог уменьшить опрос новой версией,
     * а кэш ещё хранить прежнее число ответов.
     */
    val clamped = if (total > 0) answered.coerceAtMost(total) else answered

    return SurveyProgress(answered = clamped, total = if (total > 0) total else 0)
}
