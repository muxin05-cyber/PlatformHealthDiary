package com.example.healthdiary.feature.helper.domain

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.ProfileRepository
import com.example.healthdiary.data.repository.SurveyRepository

/**
 * Собирает сводку о пользователе для комплексных запросов Советчика.
 *
 * В модель уходит медицински необходимый минимум: период, возрастная
 * группа ([HelperContextFormat.ageGroup] — не точный возраст), хронические
 * заболевания, аллергии, препараты, заметки профиля и ответы на опросы
 * за этот период.
 *
 * Город не отправляется: вместе с возрастом и заболеваниями он делает
 * человека узнаваемым, а для ответа Советчика не нужен. Имя, фамилия и
 * фотография в контекст не попадают никогда.
 *
 * Данные читаются из локальной БД и расшифровываются; наружу
 * они уходят только вместе с запросом к Советчику.
 */
class HelperContextBuilder(
    private val accountId: String,
    private val surveyRepository: SurveyRepository,
    private val profileRepository: ProfileRepository
) {

    suspend fun build(periodDays: Int = DEFAULT_PERIOD_DAYS): String {

        val since = System.currentTimeMillis() - periodDays * DAY_MILLIS

        val profile = profileRepository.load(accountId)
        val answers = surveyRepository.loadRecentAnswers(accountId, since)

        return buildString {

            appendLine("Период: последние $periodDays дней")

            if (profile.age.isNotBlank()) {
                // Точный возраст остаётся на устройстве: см. javadoc класса.
                HelperContextFormat.ageGroup(profile.age)?.let { group ->
                    appendLine("Возрастная группа: $group")
                }
            }

            if (profile.chronicDiseases.isNotEmpty()) {
                appendLine("Хронические заболевания: ${profile.chronicDiseases.joinToString(", ")}")
            }

            if (profile.allergies.isNotBlank()) {
                appendLine("Аллергии: ${profile.allergies}")
            }

            if (profile.medications.isNotEmpty()) {
                val medications = profile.medications.joinToString("; ") { medication ->
                    buildString {
                        append(medication.name)
                        if (medication.dosage.isNotBlank()) append(", ${medication.dosage}")
                        if (medication.frequency.isNotBlank()) append(", ${medication.frequency}")
                    }
                }
                appendLine("Принимаемые препараты: $medications")
            }

            if (profile.healthNotes.isNotBlank()) {
                appendLine("Заметки: ${profile.healthNotes}")
            }

            appendLine()

            if (answers.isEmpty()) {
                appendLine("Ответов на опросы за период нет.")
            } else {
                appendLine("Ответы на опросы (${answers.size}):")

                answers.forEach { answer ->
                    val date = DateFormats.isoToDisplay(
                        DateFormats.isoOf(answer.answeredAt)
                    )
                    appendLine("- $date: ${answer.question} → ${answer.answer}")
                }
            }
        }
    }

    private companion object {
        const val DEFAULT_PERIOD_DAYS = 7
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
