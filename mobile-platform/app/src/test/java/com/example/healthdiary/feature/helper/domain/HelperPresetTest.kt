package com.example.healthdiary.feature.helper.domain

import com.example.healthdiary.feature.helper.domain.model.HelperPreset
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperPresetTest {

    private val context = "Период: последние 7 дней\n" +
            "Принимаемые препараты: магний, 1 таблетка, вечером\n" +
            "Ответы на опросы (1):\n- 21.10.2026: Как спали? → Плохо"

    @Test
    fun `каждый пресет передаёт инструкцию и данные пользователя`() {

        HelperPreset.entries.forEach { preset ->

            val prompt = preset.buildPrompt(context)

            assertTrue(
                "Инструкция пресета ${preset.name} потерялась",
                prompt.startsWith(preset.instruction)
            )

            assertTrue(
                "Данные пользователя не попали в запрос ${preset.name}",
                prompt.contains(context)
            )

            assertTrue(
                "В запросе нет пояснения, что данные — пользователя",
                prompt.contains("Данные пользователя:")
            )
        }
    }

    @Test
    fun `пресеты не дублируют друг друга`() {

        val instructions = HelperPreset.entries.map { it.instruction }

        assertTrue(
            "У двух пресетов одинаковый запрос",
            instructions.size == instructions.toSet().size
        )
    }

    @Test
    fun `у всех пресетов есть заголовок и подзаголовок`() {

        HelperPreset.entries.forEach { preset ->

            assertTrue(preset.title.isNotBlank())
            assertTrue(preset.subtitle.isNotBlank())
        }
    }
}
