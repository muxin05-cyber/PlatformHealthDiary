package com.example.healthdiary.feature.survey.domain

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.data.remote.dto.SurveyRuleDto

/**
 * Маршрутизация прохождения по правилам перехода опроса.
 *
 * Два режима — какой из них действует, решает наличие правил:
 *
 * **1. У опроса есть правила** ([rules] не пуст) — движение идёт
 * **только по правилам**, линейного «следующего по порядку» нет:
 *  a) **правило по варианту** — ребро с `from == код текущего вопроса`,
 *     `isFromTop = false` и совпавшим ответом: сначала совпадение по
 *     `optionIndex` (подпись варианта под этим индексом равна выбранной),
 *     затем по тексту `answer`; для множественного выбора варианты
 *     проверяются в порядке вопроса;
 *  b) **общее правило** — ребро `from == код текущего вопроса`,
 *     `isFromTop = true` (цель — не сам вопрос);
 *  c) вопрос **«да/нет»** с правилами по вариантам: если ни одно не
 *     совпало, опрос **не заканчивается** — переход идёт линейно, к
 *     следующему вопросу списка. У «да/нет» всего два ответа, поэтому
 *     несовпадение — это испорченное определение (пустые подписи в
 *     старом кэше, правило на отсутствующий вопрос), а не конец
 *     маршрута: молча завершать опрос после первого вопроса нельзя;
 *  d) остальные вопросы: если ни одного правила не сработало — **опрос
 *     завершён**: пропущенный вопрос не догоняется линейным переходом.
 *
 * **2. Правил нет** ([rules] пуст — старый сервер или кэш до v224) —
 * прежний линейный порядок: следующий вопрос списка, `null` — последний.
 *
 * Зачем так. Раньше после прыжка линейный фолбэк работал и при
 * непустых правилах: в опросе Q1 («Да» → Q3, «Нет» → Q2) после ответа
 * «Да» пациент видел Q3, а затем получал Q2 — вопрос, который ветка
 * как раз пропускает. Правила конструктора авторитетны: они описывают
 * маршрут целиком, а не только точки ветвления.
 *
 * Почему для «да/нет» фолбэк всё-таки линейный. Совпадение ответа с
 * правилом для него нормализовано ([yesNoBranchIndex]): «Да»/«yes»/«1»/
 * «true» — это индекс 0, «Нет»/«no»/«0»/«false» — 1, даже когда
 * `options` пустые. Если и после этого правило не нашлось, данные
 * определения неполные, и линейный шаг — единственное, что не теряет
 * остальные вопросы пациента.
 *
 * Единственное исключение из «только по правилам» для остальных типов —
 * вопрос **без кода** ([SurveyQuestionDto.questionCode] пуст): адресовать
 * ребро нечем, и такой вопрос проходится линейно (иначе прохождение
 * встало бы на нём). Правило, ведущее на отсутствующий вопрос или на сам
 * вопрос, игнорируется: «Далее» должно двигать прохождение.
 *
 * Функции чистые: ни Android, ни БД, поэтому проверяются JVM-тестами.
 */
object SurveyRouter {

    /**
     * Индекс следующего вопроса или `null`, если прохождение закончено.
     *
     * @param questions вопросы прохождения в порядке `order_number`
     * @param rules правила переходов с сервера (может быть пустым)
     * @param currentIndex индекс текущего вопроса
     * @param answer ответ строкой (для нескольких — склейка через `; `,
     *        но ветвление смотрит на [selectedOptions])
     * @param selectedOptions отмеченные варианты множественного выбора
     */
    fun nextIndex(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        currentIndex: Int,
        answer: String?,
        selectedOptions: List<String> = emptyList()
    ): Int? {

        val current = questions.getOrNull(currentIndex) ?: return null

        // Правил нет вовсе — прежний линейный порядок.
        if (rules.isEmpty()) {
            return linearNext(questions, currentIndex)
        }

        // Вопрос без кода: ребро адресовать нечем, шагаем по порядку.
        val currentCode = current.questionCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: return linearNext(questions, currentIndex)

        val outgoing = rules.filter { it.fromQuestionCode == currentCode }

        // a) правило выбранного варианта.
        for (choice in choicesOf(current, answer, selectedOptions)) {

            val rule = answerRule(outgoing, current, choice) ?: continue

            targetIndex(questions, rule.toQuestionCode, currentIndex)?.let { return it }
        }

        // b) общий выход с вопроса.
        val common = outgoing.firstOrNull {
            it.isFromTop && it.toQuestionCode != currentCode
        }

        targetIndex(questions, common?.toQuestionCode, currentIndex)?.let { return it }

        /*
         * c) «Да/нет» с правилами по вариантам: несовпадение не должно
         * молча заканчивать опрос. Идём линейно (см. KDoc объекта).
         */
        if (hasOptionRule(outgoing) && current.isYesNoQuestion()) {
            return linearNext(questions, currentIndex)
        }

        // d) ни одного правила не сработало — маршрут закончен.
        return null
    }

    /**
     * Есть ли из вопроса хоть один переход, по которому он продолжится,
     * если на него ответить. Нужен интерфейсу до выбора ответа: какое
     * именно правило сработает, ещё неизвестно, а без этой проверки
     * кнопка на любом вопросе с ветвлением называлась бы «Завершить»
     * ещё до выбора варианта.
     *
     * Ответ на вопрос уже учтён в [nextIndex]; здесь — взгляд «а есть ли
     * вообще исходящие рёбра» (или следующий по порядку, когда правил нет).
     */
    fun hasOutgoingRoute(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        currentIndex: Int
    ): Boolean {

        val current = questions.getOrNull(currentIndex) ?: return false

        if (rules.isEmpty()) {
            return linearNext(questions, currentIndex) != null
        }

        val currentCode = current.questionCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: return linearNext(questions, currentIndex) != null

        val outgoing = rules.filter { it.fromQuestionCode == currentCode }

        if (outgoing.any { rule ->
                targetIndex(questions, rule.toQuestionCode, currentIndex) != null
            }
        ) {
            return true
        }

        /*
         * «Да/нет» с правилами по вариантам продолжается линейно, даже
         * если ни одно правило не применимо (см. [nextIndex]): кнопка
         * не должна называться «Завершить» на вопросе, который продолжится.
         */
        return current.isYesNoQuestion() &&
                hasOptionRule(outgoing) &&
                linearNext(questions, currentIndex) != null
    }

    /** Следующий по линейному порядку; `null` — вопрос последний. */
    fun linearNext(questions: List<SurveyQuestionDto>, currentIndex: Int): Int? =
        if (currentIndex + 1 in questions.indices) currentIndex + 1 else null

    /**
     * Сколько вопросов ещё может быть на маршруте начиная с [fromIndex]
     * (сам вопрос включительно).
     *
     * Нужно полосе прогресса: при ветвлении точное число вопросов
     * заранее неизвестно, и «3 из 10» врёт — маршрут может закончиться
     * на пятом вопросе или увести в дополнительные. Поэтому экран
     * считает не «осталось вопросов», а долю пройденного, а длину
     * остатка оценивает по самому длинному возможному пути от текущего
     * вопроса. Когда пациент выбирает более короткую ветку, оценка
     * пересчитывается и процент подрастает — это честнее, чем
     * постоянный знаменатель.
     *
     * Граф маленький (десятки вопросов), поэтому обход без мемоизации:
     * защита от циклов — множество уже посещённых вопросов на пути.
     * Ответвления без перехода считаются концом маршрута.
     */
    fun remainingRouteLength(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        fromIndex: Int
    ): Int = longestFrom(
        questions = questions,
        rules = rules,
        index = fromIndex,
        visited = mutableSetOf(),
        depth = 0
    )

    private fun longestFrom(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        index: Int,
        visited: MutableSet<Int>,
        depth: Int
    ): Int {

        if (index !in questions.indices) return 0

        /*
         * Проверка посещённых — до ограничения глубины: повторный
         * заход в вопрос на том же пути даёт ноль, иначе кольцевые
         * правила раздували бы остаток до бесконечности.
         */
        if (!visited.add(index)) return 0

        // Страховка от длинного маршрута: больше вопросов, чем есть
        // в опросе, пройти нельзя.
        if (depth >= questions.size) {
            visited.remove(index)
            return 1
        }

        val next = nextCandidates(questions, rules, index)

        val best = next.maxOfOrNull { candidate ->
            longestFrom(questions, rules, candidate, visited, depth + 1)
        } ?: 0

        visited.remove(index)

        return 1 + best
    }

    /**
     * Все возможные следующие вопросы: цели правил (по вариантам и
     * общих) либо следующий по порядку, если правил нет или у вопроса
     * нет кода.
     */
    private fun nextCandidates(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        index: Int
    ): List<Int> {

        val current = questions.getOrNull(index) ?: return emptyList()

        if (rules.isEmpty()) {
            return listOfNotNull(linearNext(questions, index))
        }

        val code = current.questionCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: return listOfNotNull(linearNext(questions, index))

        return rules
            .filter { it.fromQuestionCode == code }
            .mapNotNull { rule -> targetIndex(questions, rule.toQuestionCode, index) }
            .distinct()
    }

    /**
     * Ответы, которые проверяются на вариантное правило. Для
     * множественного выбора — отмеченные варианты в порядке вопроса
     * (как чекбоксы в вебе), иначе — строка ответа.
     */
    private fun choicesOf(
        question: SurveyQuestionDto,
        answer: String?,
        selectedOptions: List<String>
    ): List<String> {

        if (selectedOptions.isNotEmpty()) {

            val ordered = question.options.filter { it in selectedOptions }

            return ordered.ifEmpty { selectedOptions }
        }

        return listOfNotNull(answer?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** Есть ли у вопроса правило, привязанное к варианту по индексу. */
    private fun hasOptionRule(outgoing: List<SurveyRuleDto>): Boolean =
        outgoing.any { !it.isFromTop && it.optionIndex != null }

    /**
     * Вариантное правило для выбранного ответа: сначала по `optionIndex`
     * (если подпись варианта совпала), затем по тексту `answer` —
     * одинаковые подписи вариантов не должны отправлять не в ту ветку.
     *
     * Для «да/нет» между этими шагами есть нормализация: подписи могли
     * не прийти вовсе (`["", ""]` в старом кэше), а ответ — прийти
     * словами сервера. Тогда правило ищется по индексу ветки «да/нет»
     * ([yesNoBranchIndex]); текст правила сравнивается так же.
     */
    private fun answerRule(
        outgoing: List<SurveyRuleDto>,
        question: SurveyQuestionDto,
        choice: String
    ): SurveyRuleDto? {

        // 1) Подпись варианта под индексом правила — прежнее поведение.
        outgoing.firstOrNull { rule ->
            !rule.isFromTop &&
                    rule.optionIndex != null &&
                    question.options.getOrNull(rule.optionIndex) == choice
        }?.let { return it }

        // 2) «Да/нет»: индекс ветки известен по самому ответу.
        if (question.isYesNoQuestion()) {

            val branch = yesNoBranchIndex(choice)

            if (branch != null) {
                outgoing.firstOrNull { rule ->
                    !rule.isFromTop && rule.optionIndex == branch
                }?.let { return it }
            }
        }

        // 3) Текст ответа правила (для «да/нет» — тоже нормализованный).
        return outgoing.firstOrNull { rule ->
            !rule.isFromTop && answerMatches(question, rule.answer, choice)
        }
    }

    /**
     * Текст правила совпадает с выбором. Для «да/нет» сравниваются
     * индексы ветки: «Да» и «yes» — один и тот же ответ.
     */
    private fun answerMatches(
        question: SurveyQuestionDto,
        ruleAnswer: String?,
        choice: String
    ): Boolean {

        val expected = ruleAnswer?.trim()?.takeIf { it.isNotEmpty() } ?: return false

        if (expected == choice) return true

        if (!question.isYesNoQuestion()) return false

        val expectedBranch = yesNoBranchIndex(expected) ?: return false

        return expectedBranch == yesNoBranchIndex(choice)
    }

    /** Индекс вопроса по коду; текущий вопрос целью не считается. */
    private fun targetIndex(
        questions: List<SurveyQuestionDto>,
        code: String?,
        currentIndex: Int
    ): Int? {

        if (code.isNullOrBlank()) {
            return null
        }

        val index = questions.indexOfFirst { it.questionCode == code }

        return index.takeIf { it >= 0 && it != currentIndex }
    }
}
