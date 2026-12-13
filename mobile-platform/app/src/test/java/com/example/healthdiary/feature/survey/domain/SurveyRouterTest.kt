package com.example.healthdiary.feature.survey.domain

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.data.remote.dto.SurveyRuleDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Маршрутизация прохождения по правилам перехода.
 *
 * Семантика ([SurveyRouter]):
 *  • правила есть — идём **только** по ним: вариант → общий выход
 *    (`isFromTop`) → **конец опроса**, линейного «следующего по
 *    порядку» нет;
 *  • исключение — вопрос «да/нет» (`yes_no`/`yesno`) с правилами по
 *    вариантам: если ни одно правило не совпало, опрос не заканчивается
 *    молча, а продолжается линейно (см. тесты ниже);
 *  • правил нет — прежний линейный порядок `order_number`.
 *
 * Здесь же сценарий из бага (ответ «Да» не должен приводить на
 * пропущенный Q2), терминальный вопрос с правилами, множественный
 * выбор, неизвестные коды и общий выход.
 */
class SurveyRouterTest {

    // ── Сценарий из бага ────────────────────────────────────────────

    /** Q1: «Да» → Q3, «Нет» → Q2 — ровно тот опрос, на котором был баг. */
    private val bugQuestions = listOf(
        single("1", "Q1", listOf("Да", "Нет")),
        single("2", "Q2", listOf("Да", "Нет")),
        single("3", "Q3", listOf("Да", "Нет"))
    )

    private val bugRules = listOf(
        rule("Q1", "Q3", answer = "Да", optionIndex = 0),
        rule("Q1", "Q2", answer = "Нет", optionIndex = 1)
    )

    @Test
    fun `баг - ответ Да ведёт Q1 - Q3 - завершение, пропуская Q2`() {

        // Q1 «Да» → Q3: Q2 ветка пропускает.
        assertEquals(
            2,
            next(bugQuestions, bugRules, currentIndex = 0, answer = "Да")
        )

        // Q3 — терминальный: ни одного исходящего правила нет,
        // поэтому опрос завершается, а не идёт линейно на Q2.
        assertNull(next(bugQuestions, bugRules, currentIndex = 2, answer = "Да"))
        assertNull(next(bugQuestions, bugRules, currentIndex = 2, answer = "Нет"))

        // Весь маршрут — два вопроса, не три.
        assertEquals(
            listOf(0, 2),
            walk(bugQuestions, bugRules, answers = mapOf(0 to "Да"))
        )
    }

    @Test
    fun `баг - ответ Нет ведёт Q1 - Q2 - завершение`() {

        assertEquals(
            1,
            next(bugQuestions, bugRules, currentIndex = 0, answer = "Нет")
        )

        assertNull(next(bugQuestions, bugRules, currentIndex = 1, answer = "Да"))

        assertEquals(
            listOf(0, 1),
            walk(bugQuestions, bugRules, answers = mapOf(0 to "Нет"))
        )
    }

    @Test
    fun `терминальный вопрос с правилами не тянет линейный следующий`() {

        // Правила есть только у Q1; у Q2 исходящих рёбер нет —
        // вариант «Да» на Q1 не имеет правила в этом опросе.
        val questions = listOf(
            single("1", "Q1", listOf("Да", "Нет")),
            single("2", "Q2", listOf("Да", "Нет")),
            single("3", "Q3", listOf("Да", "Нет"))
        )

        val rules = listOf(rule("Q1", "Q3", answer = "Да", optionIndex = 0))

        // Q1 «Нет» — правила нет, правила у опроса есть: конец опроса.
        assertNull(next(questions, rules, currentIndex = 0, answer = "Нет"))

        // Q3 — последний по списку, переходов нет.
        assertNull(next(questions, rules, currentIndex = 2, answer = "Да"))
    }

    @Test
    fun `вопрос посередине маршрута завершает опрос, если у него нет правил`() {

        val questions = listOf(
            single("1", "Q1", listOf("Да", "Нет")),
            single("2", "Q2", listOf("Да", "Нет")),
            single("3", "Q3", listOf("Да", "Нет"))
        )

        // Единственное правило ведёт на Q2, у Q2 переходов нет.
        val rules = listOf(rule("Q1", "Q2", answer = "Нет", optionIndex = 1))

        assertEquals(listOf(0, 1), walk(questions, rules, answers = mapOf(0 to "Нет")))
    }

    // ── Общий выход (`isFromTop`) ────────────────────────────────────

    @Test
    fun `общий выход срабатывает, когда вариантного правила нет`() {

        val questions = listOf(text("1", "Q1"), text("2", "Q2"), text("3", "Q3"))

        val rules = listOf(rule("Q1", "Q3", isFromTop = true))

        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "что-то"))
    }

    @Test
    fun `вариантное правило важнее общего выхода`() {

        val rules = listOf(
            rule("Q1", "Q2", isFromTop = true),
            rule("Q1", "Q3", answer = "Да", optionIndex = 0)
        )

        assertEquals(2, next(bugQuestions, rules, currentIndex = 0, answer = "Да"))

        // Вариантного правила для «Нет» нет — работает общий выход.
        assertEquals(1, next(bugQuestions, rules, currentIndex = 0, answer = "Нет"))
    }

    @Test
    fun `общий выход на тот же вопрос игнорируется и опрос завершается`() {

        val questions = listOf(single("1", "Q1", listOf("Да", "Нет")), text("2", "Q2"))

        // Ребро «само в себя»: «Далее» на месте не оставляет.
        val rules = listOf(rule("Q1", "Q1", isFromTop = true))

        assertNull(next(questions, rules, currentIndex = 0, answer = "Да"))
    }

    @Test
    fun `общий выход ведёт на терминальный вопрос, и опрос завершается`() {

        val questions = listOf(
            single("1", "Q1", listOf("Да")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        val rules = listOf(rule("Q1", "Q3", isFromTop = true))

        assertEquals(listOf(0, 2), walk(questions, rules, answers = mapOf(0 to "Да")))
    }

    // ── Опрос без правил ────────────────────────────────────────────

    @Test
    fun `без правил вопросы идут по порядку, последний - конец опроса`() {

        val questions = listOf(text("1", "Q1"), text("2", "Q2"), text("3", "Q3"))

        assertEquals(1, next(questions, emptyList(), currentIndex = 0, answer = "а"))
        assertEquals(2, next(questions, emptyList(), currentIndex = 1, answer = "б"))
        assertNull(next(questions, emptyList(), currentIndex = 2, answer = "в"))

        assertEquals(
            listOf(0, 1, 2),
            walk(questions, emptyList(), answers = mapOf(0 to "а", 1 to "б"))
        )
    }

    @Test
    fun `без правил вопрос без кода и с кодом проходятся одинаково`() {

        val questions = listOf(
            single("1", null, listOf("Да", "Нет")),
            single("2", "Q2", listOf("Да", "Нет"))
        )

        assertEquals(1, next(questions, emptyList(), currentIndex = 0, answer = "Да"))
        assertNull(next(questions, emptyList(), currentIndex = 1, answer = "Да"))
    }

    // ── Множественный выбор ─────────────────────────────────────────

    @Test
    fun `множественный выбор - правило срабатывает по любому отмеченному варианту`() {

        val questions = listOf(
            multiple("1", "Q1", listOf("Зрение", "Слух", "Сон")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        val rules = listOf(rule("Q1", "Q3", answer = "Слух", optionIndex = 1))

        assertEquals(
            2,
            next(
                questions,
                rules,
                currentIndex = 0,
                answer = "Зрение; Слух",
                selectedOptions = listOf("Зрение", "Слух")
            )
        )
    }

    @Test
    fun `множественный выбор - без совпадения и без общего выхода опрос завершается`() {

        val questions = listOf(
            multiple("1", "Q1", listOf("Зрение", "Слух", "Сон")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        val rules = listOf(rule("Q1", "Q3", answer = "Слух", optionIndex = 1))

        // Ни один отмеченный вариант не совпал с правилом, а линейного
        // перехода при непустых правилах нет.
        assertNull(
            next(
                questions,
                rules,
                currentIndex = 0,
                answer = "Зрение; Сон",
                selectedOptions = listOf("Зрение", "Сон")
            )
        )
    }

    @Test
    fun `множественный выбор - первое подходящее правило по порядку вопроса`() {

        val questions = listOf(
            multiple("1", "Q1", listOf("Зрение", "Слух", "Сон")),
            text("2", "Q2"),
            text("3", "Q3"),
            text("4", "Q4")
        )

        val rules = listOf(
            rule("Q1", "Q4", answer = "Слух", optionIndex = 1),
            rule("Q1", "Q3", answer = "Сон", optionIndex = 2)
        )

        // Отмечены «Слух» и «Сон»: варианты проверяются в порядке вопроса,
        // «Слух» идёт первым — ведёт на Q4.
        assertEquals(
            3,
            next(
                questions,
                rules,
                currentIndex = 0,
                answer = "Слух; Сон",
                selectedOptions = listOf("Сон", "Слух")
            )
        )
    }

    @Test
    fun `множественный выбор - работает общий выход`() {

        val questions = listOf(
            multiple("1", "Q1", listOf("Зрение", "Слух")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        val rules = listOf(rule("Q1", "Q3", isFromTop = true))

        assertEquals(
            2,
            next(
                questions,
                rules,
                currentIndex = 0,
                answer = "Зрение",
                selectedOptions = listOf("Зрение")
            )
        )
    }

    // ── Совпадение варианта: optionIndex и текст ────────────────────

    @Test
    fun `optionIndex важнее текста варианта`() {

        val questions = listOf(
            single("1", "Q1", listOf("Да", "Нет")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        val rules = listOf(
            rule("Q1", "Q2", answer = "Нет", optionIndex = 1),
            rule("Q1", "Q3", answer = "Да")
        )

        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "Нет"))
        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "Да"))
    }

    // ── Неизвестные коды и битые правила ────────────────────────────

    @Test
    fun `вопрос без кода идёт линейно, даже когда правила есть`() {

        val questions = listOf(
            single("1", null, listOf("Да", "Нет")),
            text("2", "Q2")
        )

        val rules = listOf(rule("Q1", "Q2", answer = "Да", optionIndex = 0))

        // Адресовать ребро нечем: шагаем по порядку, но не падаем.
        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "Да"))
    }

    @Test
    fun `правило на отсутствующий вопрос опрос не двигает и не роняет`() {

        val questions = listOf(
            single("1", "Q1", listOf("Да", "Нет")),
            text("2", "Q2")
        )

        val rules = listOf(rule("Q1", "Q99", answer = "Да", optionIndex = 0))

        // Правило есть, но цели нет: маршрут закончен, а не линейный шаг.
        assertNull(next(questions, rules, currentIndex = 0, answer = "Да"))
    }

    @Test
    fun `правило на отсутствующий вопрос уступает общему выходу`() {

        val questions = listOf(
            single("1", "Q1", listOf("Да", "Нет")),
            text("2", "Q2")
        )

        val rules = listOf(
            rule("Q1", "Q99", answer = "Да", optionIndex = 0),
            rule("Q1", "Q2", isFromTop = true)
        )

        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "Да"))
    }

    @Test
    fun `пустой список вопросов - конец опроса`() {

        assertNull(next(emptyList(), emptyList(), currentIndex = 0, answer = "Да"))
        assertNull(next(emptyList(), bugRules, currentIndex = 0, answer = "Да"))
    }

    @Test
    fun `индекс вне списка вопросов - конец опроса`() {

        assertNull(next(bugQuestions, bugRules, currentIndex = 7, answer = "Да"))
        assertNull(next(bugQuestions, bugRules, currentIndex = -1, answer = "Да"))
    }

    // ── «Далее»/«Завершить» до выбора ответа ────────────────────────

    @Test
    fun `до выбора ответа видно, есть ли из вопроса переходы`() {

        // У Q1 правила есть (любой ответ ведёт дальше).
        assertTrue(
            SurveyRouter.hasOutgoingRoute(
                questions = bugQuestions,
                rules = bugRules,
                currentIndex = 0
            )
        )

        // У Q3 исходящих правил нет — там кнопка «Завершить».
        assertFalse(
            SurveyRouter.hasOutgoingRoute(
                questions = bugQuestions,
                rules = bugRules,
                currentIndex = 2
            )
        )
    }

    @Test
    fun `без правил наличие перехода повторяет линейный порядок`() {

        val questions = listOf(text("1", "Q1"), text("2", "Q2"))

        assertTrue(
            SurveyRouter.hasOutgoingRoute(questions, emptyList(), currentIndex = 0)
        )

        assertFalse(
            SurveyRouter.hasOutgoingRoute(questions, emptyList(), currentIndex = 1)
        )
    }

    @Test
    fun `без вопросов переходов нет`() {

        assertFalse(SurveyRouter.hasOutgoingRoute(emptyList(), bugRules, currentIndex = 0))
    }

    // ── Смена ответа после «Назад» ──────────────────────────────────

    @Test
    fun `маршрут пересчитывается по новому ответу`() {

        // Вернулись на Q1 и поменяли ответ: переход считается заново,
        // от прежнего маршрута ничего не зависит.
        assertEquals(2, next(bugQuestions, bugRules, currentIndex = 0, answer = "Да"))
        assertEquals(1, next(bugQuestions, bugRules, currentIndex = 0, answer = "Нет"))
    }

    // ── Длина остатка маршрута (прогресс в процентах) ───────────────

    @Test
    fun `без правил остаток - вопросы до конца списка`() {

        assertEquals(
            3,
            SurveyRouter.remainingRouteLength(
                questions = bugQuestions,
                rules = emptyList(),
                fromIndex = 0
            )
        )

        assertEquals(
            1,
            SurveyRouter.remainingRouteLength(
                questions = bugQuestions,
                rules = emptyList(),
                fromIndex = 2
            )
        )
    }

    @Test
    fun `с ветвлением остаток - самый длинный возможный путь`() {

        // Из Q1 правила ведут на Q2 и на Q3; Q2 терминальный,
        // Q3 тоже. Самый длинный путь — Q1 → Q2, два вопроса.
        assertEquals(
            2,
            SurveyRouter.remainingRouteLength(
                questions = bugQuestions,
                rules = bugRules,
                fromIndex = 0
            )
        )

        // С Q3 ответвлений нет — остаток ровно один вопрос.
        assertEquals(
            1,
            SurveyRouter.remainingRouteLength(
                questions = bugQuestions,
                rules = bugRules,
                fromIndex = 2
            )
        )
    }

    @Test
    fun `остаток не зацикливается на кольцевых правилах`() {

        val questions = listOf(
            single("1", "Q1", listOf("Да")),
            single("2", "Q2", listOf("Да"))
        )

        // Правила ведут Q1 → Q2 и Q2 → Q1: маршрут сам себя замыкает.
        val rules = listOf(
            rule("Q1", "Q2"),
            rule("Q2", "Q1")
        )

        val remaining = SurveyRouter.remainingRouteLength(
            questions = questions,
            rules = rules,
            fromIndex = 0
        )

        assertTrue("остаток ограничен числом вопросов", remaining <= questions.size)
        assertTrue("остаток положительный", remaining >= 1)
    }

    @Test
    fun `остаток вне списка вопросов - ноль`() {

        assertEquals(
            0,
            SurveyRouter.remainingRouteLength(
                questions = bugQuestions,
                rules = emptyList(),
                fromIndex = 10
            )
        )
    }

    // ── «Да/нет»: пустые и кастомные подписи вариантов ──────────────

    @Test
    fun `yesno с пустыми options идёт по optionIndex`() {

        /*
         * Ровно сценарий из бага: вопрос «да/нет» пришёл с пустыми
         * подписями вариантов, но правила перехода привязаны к индексу
         * (0 — «Да», 1 — «Нет»).
         */
        val questions = listOf(
            yesNo("1", "Q1", listOf("", "")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        val rules = listOf(
            rule("Q1", "Q3", optionIndex = 0),
            rule("Q1", "Q2", optionIndex = 1)
        )

        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "Да"))
        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "Нет"))

        // Регистр, пробелы и ответы сервера словами.
        assertEquals(2, next(questions, rules, currentIndex = 0, answer = " ДА "))
        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "yes"))
        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "1"))
        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "true"))
        assertEquals(1, next(questions, rules, currentIndex = 0, answer = " no "))
        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "0"))
        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "false"))

        // Оба варианта маршрута целиком.
        assertEquals(listOf(0, 2), walk(questions, rules, answers = mapOf(0 to "Да")))
        assertEquals(listOf(0, 1), walk(questions, rules, answers = mapOf(0 to "Нет")))
    }

    @Test
    fun `yesno с кастомными подписями матчится по индексу`() {

        val questions = listOf(
            yesNo("1", "Q1", listOf("Есть", "Нет")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        val rules = listOf(
            rule("Q1", "Q3", optionIndex = 0),
            rule("Q1", "Q2", optionIndex = 1)
        )

        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "Есть"))
        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "Нет"))
    }

    @Test
    fun `yesno текст правила сравнивается без учёта регистра`() {

        val questions = listOf(
            yesNo("1", "Q1", listOf("", "")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        // Правила без optionIndex — только текст ответа.
        val rules = listOf(
            rule("Q1", "Q3", answer = "Да"),
            rule("Q1", "Q2", answer = "Нет")
        )

        assertEquals(2, next(questions, rules, currentIndex = 0, answer = "да"))
        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "NO"))
    }

    @Test
    fun `yesno без совпавшего правила продолжает опрос линейно`() {

        val questions = listOf(
            yesNo("1", "Q1", listOf("", "")),
            text("2", "Q2"),
            text("3", "Q3")
        )

        // Правило есть только у «Да»: «Нет» не совпадает ни с чем.
        val rules = listOf(rule("Q1", "Q3", optionIndex = 0))

        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "Нет"))
        assertEquals(listOf(0, 1), walk(questions, rules, answers = mapOf(0 to "Нет")))

        // Кнопка «Далее», а не «Завершить»: вопрос продолжится.
        assertTrue(SurveyRouter.hasOutgoingRoute(questions, rules, currentIndex = 0))
    }

    @Test
    fun `yesno с правилом на отсутствующий вопрос продолжает линейно`() {

        val questions = listOf(yesNo("1", "Q1", listOf("", "")), text("2", "Q2"))

        // Правило совпало, но цели в опросе нет.
        val rules = listOf(rule("Q1", "Q99", optionIndex = 0))

        assertEquals(1, next(questions, rules, currentIndex = 0, answer = "Да"))
    }

    @Test
    fun `yesno последний по списку всё равно завершает опрос`() {

        val questions = listOf(text("1", "Q1"), yesNo("2", "Q2", listOf("", "")))

        val rules = listOf(
            rule("Q1", "Q2", isFromTop = true),
            rule("Q2", "Q99", optionIndex = 0)
        )

        // Линейного следующего нет — завершение, а не зависание.
        assertNull(next(questions, rules, currentIndex = 1, answer = "Да"))
    }

    @Test
    fun `не yesno без совпадения по-прежнему завершает опрос`() {

        // Прежняя семантика остальных типов не меняется: правила
        // авторитетны, линейного догона после ветки нет.
        val questions = listOf(
            question("1", "Q1", "choice", emptyList()),
            text("2", "Q2")
        )

        val rules = listOf(rule("Q1", "Q2", optionIndex = 0))

        assertNull(next(questions, rules, currentIndex = 0, answer = "Да"))
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Проходит опрос до конца: возвращает индексы вопросов по порядку. */
    private fun walk(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        answers: Map<Int, String>
    ): List<Int> {

        val route = mutableListOf<Int>()

        var index: Int? = 0

        while (index != null && index in questions.indices && route.size <= questions.size) {

            route += index

            index = SurveyRouter.nextIndex(
                questions = questions,
                rules = rules,
                currentIndex = index,
                answer = answers[index]
            )
        }

        return route
    }

    private fun next(
        questions: List<SurveyQuestionDto>,
        rules: List<SurveyRuleDto>,
        currentIndex: Int,
        answer: String?,
        selectedOptions: List<String> = emptyList()
    ): Int? = SurveyRouter.nextIndex(
        questions = questions,
        rules = rules,
        currentIndex = currentIndex,
        answer = answer,
        selectedOptions = selectedOptions
    )

    private fun rule(
        from: String,
        to: String,
        answer: String? = null,
        optionIndex: Int? = null,
        isFromTop: Boolean = false
    ) = SurveyRuleDto(
        fromQuestionCode = from,
        toQuestionCode = to,
        answer = answer,
        optionIndex = optionIndex,
        isFromTop = isFromTop,
        kind = "normal"
    )

    private fun single(id: String, code: String?, options: List<String>) =
        question(id, code, "choice", options)

    private fun yesNo(id: String, code: String?, options: List<String>) =
        question(id, code, "yes_no", options)

    private fun multiple(id: String, code: String?, options: List<String>) =
        question(id, code, "multiple_choice", options)

    private fun text(id: String, code: String?) =
        question(id, code, "text", emptyList())

    private fun question(
        id: String,
        code: String?,
        type: String,
        options: List<String>
    ) = SurveyQuestionDto(
        surveyInstanceQuestionId = "siq-$id",
        questionId = "q-$id",
        text = "Вопрос $id",
        options = options,
        type = type,
        questionCode = code
    )
}
