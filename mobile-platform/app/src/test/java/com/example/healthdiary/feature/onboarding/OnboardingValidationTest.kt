package com.example.healthdiary.feature.onboarding

import com.example.healthdiary.feature.onboarding.domain.OnboardingDraft
import com.example.healthdiary.feature.onboarding.domain.OnboardingValidation
import com.example.healthdiary.feature.profile.domain.model.ProfileMedication
import com.example.healthdiary.feature.profile.domain.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Правила шага «О себе» — без Android и без БД.
 *
 * Проверяется то, что пациент видит на экране: без имени или без
 * фамилии дальше не пускает, возраст 1–120 и необязателен, а
 * сохранение попадает в нужные поля профиля и не стирает остальное
 * (аллергии, препараты, заметки, фото).
 */
class OnboardingValidationTest {

    @Test
    fun `пустое имя не пропускает шаг`() {

        val errors = OnboardingValidation.errors(
            OnboardingDraft(firstName = "", secondName = "Петрова")
        )

        assertNotNull(errors.firstName)
        assertTrue(errors.hasErrors)
        assertEquals(
            OnboardingValidation.FIRST_NAME_REQUIRED_MESSAGE,
            errors.firstName
        )
        assertNull("фамилия заполнена — ошибки нет", errors.secondName)
    }

    @Test
    fun `пробелы вместо имени не проходят`() {

        val errors = OnboardingValidation.errors(
            OnboardingDraft(firstName = "   ", secondName = "Петрова")
        )

        assertNotNull(errors.firstName)
        assertTrue(errors.hasErrors)
    }

    @Test
    fun `пустая фамилия не пропускает шаг`() {

        val errors = OnboardingValidation.errors(
            OnboardingDraft(firstName = "Анна", secondName = "")
        )

        assertNotNull(errors.secondName)
        assertTrue(errors.hasErrors)
        assertEquals(
            OnboardingValidation.SECOND_NAME_REQUIRED_MESSAGE,
            errors.secondName
        )
        assertNull("имя заполнено — ошибки нет", errors.firstName)
    }

    @Test
    fun `пробелы вместо фамилии не проходят`() {

        val errors = OnboardingValidation.errors(
            OnboardingDraft(firstName = "Анна", secondName = "   ")
        )

        assertNotNull(errors.secondName)
        assertTrue(errors.hasErrors)
    }

    @Test
    fun `заполненные имя и фамилия ошибок не дают`() {

        val errors = OnboardingValidation.errors(
            OnboardingDraft(firstName = "Анна", secondName = "Петрова")
        )

        assertFalse(errors.hasErrors)
        assertNull(errors.firstName)
        assertNull(errors.secondName)
    }

    @Test
    fun `возраст вне диапазона — ошибка`() {

        listOf("0", "121", "999", "-1", "12 лет", "тридцать").forEach { age ->

            val errors = OnboardingValidation.errors(
                OnboardingDraft(
                    firstName = "Анна",
                    secondName = "Петрова",
                    age = age
                )
            )

            assertEquals(
                "возраст «$age» должен быть отклонён",
                OnboardingValidation.AGE_RANGE_MESSAGE,
                errors.age
            )

            assertTrue(errors.hasErrors)
        }
    }

    @Test
    fun `границы возраста проходят`() {

        listOf("1", "120", " 34 ").forEach { age ->

            val errors = OnboardingValidation.errors(
                OnboardingDraft(
                    firstName = "Анна",
                    secondName = "Петрова",
                    age = age
                )
            )

            assertNull("возраст «$age» должен быть принят", errors.age)
            assertFalse(errors.hasErrors)
        }
    }

    @Test
    fun `пустой возраст необязателен`() {

        listOf("", "   ").forEach { age ->

            assertNull(
                OnboardingValidation.ageError(age)
            )
        }
    }

    @Test
    fun `ошибки имени, фамилии и возраста собираются вместе`() {

        val errors = OnboardingValidation.errors(
            OnboardingDraft(firstName = "", secondName = " ", age = "200")
        )

        assertNotNull(errors.firstName)
        assertNotNull(errors.secondName)
        assertNotNull(errors.age)
        assertTrue(errors.hasErrors)
    }

    @Test
    fun `заполненное попадает в свои поля профиля`() {

        val updated = OnboardingValidation.applyTo(
            profile = UserProfile(),
            draft = OnboardingDraft(
                firstName = "  Анна ",
                secondName = " Петрова ",
                age = " 34 ",
                city = " Казань ",
                diseases = listOf(" Мигрень ", "Астма")
            )
        )

        assertEquals("Анна", updated.firstName)
        assertEquals("Петрова", updated.secondName)
        assertEquals("34", updated.age)
        assertEquals("Казань", updated.placeOfInhabit)
        assertEquals(listOf("Мигрень", "Астма"), updated.chronicDiseases)
    }

    @Test
    fun `остальные поля профиля не теряются`() {

        val existing = UserProfile(
            firstName = "Старое имя",
            secondName = "Старая фамилия",
            age = "30",
            placeOfInhabit = "Пермь",
            chronicDiseases = listOf("Гастрит"),
            allergies = "Пенициллин",
            medications = listOf(
                ProfileMedication(
                    name = "Магне B6",
                    dosage = "1 таблетка",
                    frequency = "вечером"
                )
            ),
            healthNotes = "Сплю плохо в жару",
            photoPath = "/files/media/avatars/account-1.jpg"
        )

        val updated = OnboardingValidation.applyTo(
            profile = existing,
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "Петрова",
                age = "34",
                city = "Казань",
                diseases = listOf("Мигрень")
            )
        )

        /* Заполнялись только поля шага «О себе». */
        assertEquals("Анна", updated.firstName)
        assertEquals("Петрова", updated.secondName)
        assertEquals("34", updated.age)
        assertEquals("Казань", updated.placeOfInhabit)
        assertEquals(listOf("Мигрень"), updated.chronicDiseases)

        /* Всё остальное — как было. */
        assertEquals("Пенициллин", updated.allergies)
        assertEquals(existing.medications, updated.medications)
        assertEquals("Сплю плохо в жару", updated.healthNotes)
        assertEquals(existing.photoPath, updated.photoPath)
    }

    @Test
    fun `пустые и повторные заболевания отбрасываются`() {

        val updated = OnboardingValidation.applyTo(
            profile = UserProfile(),
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "Петрова",
                diseases = listOf("Мигрень", "  ", "Мигрень", "Астма")
            )
        )

        assertEquals(listOf("Мигрень", "Астма"), updated.chronicDiseases)
    }

    @Test
    fun `снятые заболевания не возвращаются при сохранении`() {

        val existing = UserProfile(chronicDiseases = listOf("Гастрит", "Мигрень"))

        val updated = OnboardingValidation.applyTo(
            profile = existing,
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "Петрова",
                diseases = listOf("Мигрень")
            )
        )

        assertEquals(listOf("Мигрень"), updated.chronicDiseases)
    }
}
