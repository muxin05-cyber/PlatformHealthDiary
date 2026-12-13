package org.backend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Обезличивание запроса перед GigaChat: e-mail, телефоны и явно
 * подписанное ФИО (аудит приватности).
 *
 * Тест без Spring и без БД — проверяется только чистая функция.
 */
class PromptRedactorTest {

    @Test
    void redactsEmail() {
        String text = "Пишите мне на pavel.petrov+diary@example.ru, отвечу вечером.";

        String redacted = PromptRedactor.redact(text);

        assertEquals(
                "Пишите мне на " + PromptRedactor.EMAIL_PLACEHOLDER + ", отвечу вечером.",
                redacted
        );
        assertFalse(redacted.contains("@"));
        assertFalse(redacted.contains("example.ru"));
    }

    @Test
    void redactsPhonesInCommonFormats() {
        String[] phones = {
                "+79161234567",
                "89161234567",
                "+7 916 123-45-67",
                "8 916 123 45 67",
                "8-916-123-45-67",
                "8 (916) 123-45-67",
                "+7 (916) 123-45-67",
                "+7\u00A0916\u00A0123\u00A045\u00A067",
                "9161234567",
                "(916) 123-45-67"
        };

        for (String phone : phones) {
            assertEquals(
                    PromptRedactor.PHONE_PLACEHOLDER,
                    PromptRedactor.redact(phone),
                    "не вычищен формат: " + phone
            );
        }
    }

    @Test
    void redactsPhoneInsideSentence() {
        String text = "Позвоните 8 (916) 123-45-67 после 18:00, если станет хуже.";

        assertEquals(
                "Позвоните " + PromptRedactor.PHONE_PLACEHOLDER
                        + " после 18:00, если станет хуже.",
                PromptRedactor.redact(text)
        );
    }

    @Test
    void redactsEmailAndPhoneTogether() {
        String redacted = PromptRedactor.redact(
                "Я — patient@healthdiary.ru, телефон +7 916 123-45-67."
        );

        assertTrue(redacted.contains(PromptRedactor.EMAIL_PLACEHOLDER));
        assertTrue(redacted.contains(PromptRedactor.PHONE_PLACEHOLDER));
        assertFalse(redacted.contains("@"));
        assertFalse(redacted.contains("916"));
    }

    /**
     * Политика — 10–11 цифр. Девять цифр встречаются в обычном медицинском
     * тексте (артикул, оценка по шкале, номер вопроса) и затираться не должны.
     */
    @Test
    void keepsNineDigitNumber() {
        String text = "Номер вопроса 123456789, шкала до 10.";

        assertEquals(text, PromptRedactor.redact(text));
    }

    @Test
    void onlyTenOrElevenDigitsAreTreatedAsPhone() {
        assertEquals(PromptRedactor.PHONE_PLACEHOLDER, PromptRedactor.redact("1234567890"));

        assertEquals(PromptRedactor.PHONE_PLACEHOLDER, PromptRedactor.redact("12345678901"));

        // 12 цифр — уже не телефонный формат: совпадение возвращается как есть.
        assertEquals("123456789012", PromptRedactor.redact("123456789012"));
    }

    @Test
    void keepsMedicalTextWithoutPersonalData() {
        String text = "Период: последние 7 дней\n" +
                "Возрастная группа: 45–59\n" +
                "Хронические заболевания: гипертония\n" +
                "Аллергии: пенициллин\n" +
                "Принимаемые препараты: магний, 1 таблетка, вечером\n" +
                "Ответы на опросы (2):\n" +
                "- 21.10.2026: Как спали? → Плохо\n" +
                "- 22.10.2026: Болит голова? → 4 из 10";

        assertEquals(text, PromptRedactor.redact(text));
    }

    @Test
    void keepsDatesAndTimes() {
        String text = "24.10.2026 в 09:00 и 20:30 давление 130/85.";

        assertEquals(text, PromptRedactor.redact(text));
    }

    @Test
    void emptyAndNullBecomeEmptyString() {
        assertEquals("", PromptRedactor.redact(""));
        assertEquals("", PromptRedactor.redact(null));
    }

    @Test
    void textWithoutPersonalDataIsSameInstance() {
        // Дешёвый и честный признак «ничего не менялось»: матчер не сработал.
        String text = "Как улучшить сон?";

        assertSame(text, PromptRedactor.redact(text));
    }

    @Test
    void redactionIsIdempotent() {
        String once = PromptRedactor.redact(
                "Почта a.b@mail.ru, телефон 8-916-123-45-67."
        );

        assertEquals(once, PromptRedactor.redact(once));
    }

    @Test
    void placeholdersDoNotLookLikeContacts() {
        // Метка сама не должна попадать под шаблоны, иначе повторная
        // редакция испортит уже обезличенный текст.
        assertFalse(PromptRedactor.EMAIL_PLACEHOLDER.contains("@"));
        assertFalse(PromptRedactor.PHONE_PLACEHOLDER.matches(".*\\d{10,}.*"));
    }

    /** Явная подпись «ФИО: …» — самый частый и однозначный случай. */
    @Test
    void redactsFullNameAfterFioLabel() {
        String redacted = PromptRedactor.redact("ФИО: Иванов Иван Иванович");

        assertEquals(PromptRedactor.NAME_PLACEHOLDER, redacted);
        assertFalse(redacted.contains("Иванов"));
    }

    /** Обороты «меня зовут», «моё имя» — ФИО вводится в предложение. */
    @Test
    void redactsNameAfterZovutPhrase() {
        assertEquals(
                PromptRedactor.NAME_PLACEHOLDER,
                PromptRedactor.redact("Меня зовут Анна Петрова")
        );

        assertEquals(
                PromptRedactor.NAME_PLACEHOLDER,
                PromptRedactor.redact("Меня зовут Анна")
        );

        assertEquals(
                PromptRedactor.NAME_PLACEHOLDER,
                PromptRedactor.redact("Моё имя — Анна")
        );

        assertEquals(
                PromptRedactor.NAME_PLACEHOLDER,
                PromptRedactor.redact("Мое имя Анна")
        );
    }

    /** Метка с тире или двоеточием: «фамилия — Смирнов». */
    @Test
    void redactsNameAfterLabelWithSeparator() {
        assertEquals(
                PromptRedactor.NAME_PLACEHOLDER,
                PromptRedactor.redact("фамилия — Смирнов")
        );

        assertEquals(
                PromptRedactor.NAME_PLACEHOLDER,
                PromptRedactor.redact("Фамилия: Смирнов")
        );

        assertEquals(
                PromptRedactor.NAME_PLACEHOLDER,
                PromptRedactor.redact("Отчество — Иванович")
        );
    }

    /**
     * Главное ограничение эвристики: медицинские фразы с заглавной буквы
     * не подписаны меткой ФИО и затираться не должны.
     */
    @Test
    void keepsMedicalPhrasesWithCapitalLetters() {
        String text = "Хронический бронхит\n" +
                "Артериальная гипертензия\n" +
                "Аллергии: Пенициллин, пыльца берёзы";

        assertEquals(text, PromptRedactor.redact(text));
    }

    /** ФИО и прямые контакты вычищаются в одном проходе, вместе. */
    @Test
    void redactsNameTogetherWithEmailAndPhone() {
        String redacted = PromptRedactor.redact(
                "Меня зовут Анна Петрова, почта anna@example.ru, "
                        + "телефон 8-916-123-45-67."
        );

        assertTrue(redacted.contains(PromptRedactor.NAME_PLACEHOLDER));
        assertTrue(redacted.contains(PromptRedactor.EMAIL_PLACEHOLDER));
        assertTrue(redacted.contains(PromptRedactor.PHONE_PLACEHOLDER));
        assertFalse(redacted.contains("Анна"));
        assertFalse(redacted.contains("916"));
    }

    /** Пустой ввод и повторная редакция ничего не ломают. */
    @Test
    void emptyTextAndRepeatedNameRedactionAreSafe() {
        assertEquals("", PromptRedactor.redact(""));

        // Строка из пробелов — не имя: метки-подсказки в ней нет.
        assertEquals("   ", PromptRedactor.redact("   "));

        String once = PromptRedactor.redact("ФИО: Иванов Иван Иванович");

        assertEquals(once, PromptRedactor.redact(once));
    }
}
