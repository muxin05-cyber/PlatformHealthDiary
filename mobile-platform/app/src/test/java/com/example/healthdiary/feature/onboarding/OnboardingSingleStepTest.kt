package com.example.healthdiary.feature.onboarding

import com.example.healthdiary.feature.onboarding.presentation.HowToUseContent
import com.example.healthdiary.feature.onboarding.presentation.OnboardingStep
import com.example.healthdiary.feature.onboarding.presentation.OnboardingSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Онбординг после регистрации — **один** шаг «О себе».
 *
 * Раньше шагов было два («О себе» и три слайда инструкции), и тесты
 * ждали двух шагов. Теперь инструкция — отдельный экран в настройках, а
 * онбординг заканчивается кнопкой «Продолжить» на единственном шаге.
 * Здесь фиксируются оба правила: шаг один, а «Как пользоваться» остаётся
 * доступным экраном с тремя слайдами.
 */
class OnboardingSingleStepTest {

    @Test
    fun `онбординг состоит из одного шага о себе`() {

        assertEquals(1, OnboardingSteps.COUNT)
        assertEquals(1, OnboardingSteps.ALL.size)
        assertEquals(OnboardingStep.ABOUT, OnboardingSteps.ALL.single())
        assertEquals("О себе", OnboardingStep.ABOUT.title)
    }

    @Test
    fun `шагов инструкции в онбординге больше нет`() {

        assertFalse(
            OnboardingSteps.ALL.any { step ->
                step.title.contains("пользоваться", ignoreCase = true)
            }
        )
    }

    @Test
    fun `как пользоваться остается экраном с тремя слайдами`() {

        assertEquals("Как пользоваться", HowToUseContent.SETTINGS_TITLE)
        assertEquals(3, HowToUseContent.slideCount)
        assertEquals(
            "слайды не должны повторяться",
            HowToUseContent.slideCount,
            HowToUseContent.slides.map { it.title }.distinct().size
        )
        assertTrue(
            HowToUseContent.slides.any { it.title.contains("Опросы") }
        )
        assertTrue(
            HowToUseContent.slides.any { it.title.contains("без интернета") }
        )
        assertTrue(
            HowToUseContent.slides.any { it.title.contains("напоминания") }
        )
    }
}
