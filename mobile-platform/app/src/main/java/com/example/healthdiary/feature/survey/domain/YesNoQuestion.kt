package com.example.healthdiary.feature.survey.domain

import com.example.healthdiary.data.remote.dto.SurveyQuestionDto

/**
 * Вопрос «да/нет» — один источник правды о его разметке.
 *
 * Конструктор присылает два кода типа: `yes_no` (реестр кодов) и `yesno`
 * (старый код, мог остаться в кэше). Правила перехода для такого вопроса
 * привязаны к варианту через `optionIndex`: 0 — «Да», 1 — «Нет».
 *
 * Почему это вынесено отдельно, а не проверяется по месту. Сервер присылал
 * `options: ["", ""]` — обе подписи пустые. Из-за этого мобильный
 * `answerInput()` считал вопрос вопросом без вариантов и рисовал
 * текстовое поле, а ответ-текст не совпадал ни с одним правилом по
 * `optionIndex`, и маршрут молча заканчивал опрос. Экран
 * ([com.example.healthdiary.feature.survey.presentation.components.answerInput])
 * и маршрутизация ([SurveyRouter]) должны принимать решение о «да/нет»
 * одинаково, поэтому код типа и нормализация ответа живут здесь.
 *
 * Функции чистые: только DTO и строки, поэтому проверяются JVM-тестами.
 */

/** Подписи вариантов по умолчанию: индекс 0 — «Да», 1 — «Нет». */
val YES_NO_OPTIONS: List<String> = listOf("Да", "Нет")

/** Коды типа вопроса «да/нет» в ответе сервера и в старом кэше. */
private val YES_NO_TYPE_CODES: Set<String> = setOf("yes_no", "yesno")

/** Вопрос отвечается «Да»/«Нет» (возможно, кастомными подписями). */
fun SurveyQuestionDto.isYesNoQuestion(): Boolean =
    type.trim().lowercase() in YES_NO_TYPE_CODES

/**
 * Индекс ветки «да/нет» по тексту ответа, `null` — текст не про «да/нет».
 *
 * Регистр и пробелы по краям не важны. Принимаются подписи, которыми
 * «да/нет» может называть сервер, старый кэш или человек: `да`/`нет`,
 * `yes`/`no`, `1`/`0`, `true`/`false`.
 */
fun yesNoBranchIndex(value: String?): Int? =
    when (value?.trim()?.lowercase()) {
        "да", "yes", "1", "true" -> 0
        "нет", "no", "0", "false" -> 1
        else -> null
    }
