package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Агрегаты пациентов для ИИ-разбора: возрастные группы, частоты заболеваний,
 * заполненность профиля.
 *
 * <p>Главное, что здесь проверяется, — наружу уходят только счётчики:
 * {@code Aggregates} не содержит ни идентификаторов, ни дат рождения, ни
 * содержимого свободных полей профиля (места проживания, аллергий, заметок).
 */
class PatientAggregatorTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private static final UUID ONE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TWO = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID THREE = UUID.fromString("33333333-3333-3333-3333-333333333333");

    /** Шифротекст возраста: тот же формат, что пишет {@code CryptoService}. */
    private static final String ENCRYPTED_AGE = "0123456789abcdef:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBB";

    /** Значение, которое не расшифровывается (нет ключа после ротации). */
    private static final String BROKEN_AGE = "fedcba9876543210:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBB";

    private final CryptoService crypto = mock(CryptoService.class);

    // ── Возраст ─────────────────────────────────────────────────────

    @Test
    void ageGroupsAreCountedByYears() {
        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(
                        birthday(ONE, TODAY.minusYears(17)),
                        birthday(TWO, TODAY.minusYears(35)),
                        birthday(THREE, TODAY.minusYears(80))
                ),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(3, aggregates.patients());
        assertEquals(0, aggregates.unknownAge());
        assertEquals(List.of(
                new PatientAggregator.AgeGroup("до 18", 1),
                new PatientAggregator.AgeGroup("35–44", 1),
                new PatientAggregator.AgeGroup("65 и старше", 1)
        ), aggregates.ageGroups());
    }

    @Test
    void missingBirthdayGoesToUnknownGroup() {
        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(
                        birthday(ONE, null),
                        birthday(TWO, TODAY.minusYears(25))
                ),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(1, aggregates.unknownAge());
        assertTrue(aggregates.ageGroups().contains(
                new PatientAggregator.AgeGroup(PatientAggregator.UNKNOWN_AGE, 1)));
        assertTrue(aggregates.ageGroups().contains(
                new PatientAggregator.AgeGroup("25–34", 1)));
    }

    /** Возрастные группы из задания: границы включительно. */
    @Test
    void ageGroupBoundariesAreInclusive() {
        assertEquals("до 18", PatientAggregator.ageGroupForYears(0));
        assertEquals("до 18", PatientAggregator.ageGroupForYears(17));
        assertEquals("18–24", PatientAggregator.ageGroupForYears(18));
        assertEquals("18–24", PatientAggregator.ageGroupForYears(24));
        assertEquals("25–34", PatientAggregator.ageGroupForYears(25));
        assertEquals("25–34", PatientAggregator.ageGroupForYears(34));
        assertEquals("35–44", PatientAggregator.ageGroupForYears(35));
        assertEquals("35–44", PatientAggregator.ageGroupForYears(44));
        assertEquals("45–54", PatientAggregator.ageGroupForYears(45));
        assertEquals("45–54", PatientAggregator.ageGroupForYears(54));
        assertEquals("55–64", PatientAggregator.ageGroupForYears(55));
        assertEquals("55–64", PatientAggregator.ageGroupForYears(64));
        assertEquals("65 и старше", PatientAggregator.ageGroupForYears(65));
        assertEquals("65 и старше", PatientAggregator.ageGroupForYears(120));

        // Мусор в свободном поле: «150 лет» группой не становится.
        assertEquals(PatientAggregator.UNKNOWN_AGE, PatientAggregator.ageGroupForYears(121));
        assertEquals(PatientAggregator.UNKNOWN_AGE, PatientAggregator.ageGroupForYears(-1));
    }

    @Test
    void ageGroupFromBirthdayKeepsItsBoundaries() {
        assertEquals("до 18", PatientAggregator.ageGroup(TODAY.minusYears(17), TODAY));
        assertEquals("18–24", PatientAggregator.ageGroup(TODAY.minusYears(18), TODAY));
        assertEquals("18–24", PatientAggregator.ageGroup(TODAY.minusYears(24), TODAY));
        assertEquals("25–34", PatientAggregator.ageGroup(TODAY.minusYears(25), TODAY));
        assertEquals("45–54", PatientAggregator.ageGroup(TODAY.minusYears(45), TODAY));
        assertEquals("65 и старше", PatientAggregator.ageGroup(TODAY.minusYears(65), TODAY));
        // Дата рождения «завтра» — ошибка данных, а не отрицательный возраст.
        assertEquals(PatientAggregator.UNKNOWN_AGE, PatientAggregator.ageGroup(TODAY.plusDays(1), TODAY));
    }

    /**
     * Главный случай из отладки: {@code users.patient_profiles.age} хранится
     * зашифрованным, и агрегатор обязан его расшифровать — иначе возраст
     * «неизвестен» при заполненном профиле.
     */
    @Test
    void encryptedProfileAgeIsDecrypted() {
        when(crypto.decrypt(ENCRYPTED_AGE)).thenReturn("45");

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(),
                List.of(profile(ONE, ENCRYPTED_AGE, null, null, null)),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(1, aggregates.patients());
        assertEquals(0, aggregates.unknownAge(), "возраст расшифрован из профиля");
        assertEquals(List.of(new PatientAggregator.AgeGroup("45–54", 1)), aggregates.ageGroups());
        assertEquals(1, aggregates.profileFill().filled());
        assertEquals(1, aggregates.profileFill().age());
    }

    /** «45 лет», « 45 », «45 г.» — одно и то же число лет. */
    @Test
    void profileAgeAcceptsFreeText() {
        assertEquals(Integer.valueOf(45), PatientAggregator.ageYears("45", crypto));
        assertEquals(Integer.valueOf(45), PatientAggregator.ageYears(" 45 ", crypto));
        assertEquals(Integer.valueOf(45), PatientAggregator.ageYears("45 лет", crypto));
        assertEquals(Integer.valueOf(45), PatientAggregator.ageYears("45 г.", crypto));

        assertNull(PatientAggregator.ageYears(null, crypto));
        assertNull(PatientAggregator.ageYears("   ", crypto));
        assertNull(PatientAggregator.ageYears("не помню", crypto));
        assertNull(PatientAggregator.ageYears("150", crypto), "неправдоподобный возраст — не возраст");
    }

    /** Нечитаемый шифротекст возраста — поле отсутствует, а не падение. */
    @Test
    void undecryptableAgeCountsAsMissing() {
        when(crypto.decrypt(BROKEN_AGE)).thenReturn(null);

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(),
                List.of(profile(ONE, BROKEN_AGE, null, null, null)),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(1, aggregates.patients());
        assertEquals(1, aggregates.unknownAge(), "возраст без ключа — «неизвестен»");
        assertEquals(List.of(new PatientAggregator.AgeGroup(PatientAggregator.UNKNOWN_AGE, 1)),
                aggregates.ageGroups());
        assertEquals(0, aggregates.profileFill().age());
    }

    /** Дата рождения точнее ручного поля: профиль её не перебивает. */
    @Test
    void birthdayWinsOverProfileAge() {
        when(crypto.decrypt(ENCRYPTED_AGE)).thenReturn("70");

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(birthday(ONE, TODAY.minusYears(30))),
                List.of(profile(ONE, ENCRYPTED_AGE, null, null, null)),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(List.of(new PatientAggregator.AgeGroup("25–34", 1)), aggregates.ageGroups(),
                "группа считается по дате рождения, а не по ручному полю");
    }

    /** Данные рождения нет, но профиль заполнен — группа из профиля. */
    @Test
    void profileAgeFillsUnknownBirthday() {
        when(crypto.decrypt(ENCRYPTED_AGE)).thenReturn("30 лет");

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(birthday(ONE, null)),
                List.of(profile(ONE, ENCRYPTED_AGE, null, null, null)),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(0, aggregates.unknownAge());
        assertEquals(List.of(new PatientAggregator.AgeGroup("25–34", 1)), aggregates.ageGroups());
    }

    // ── Профиль: заполненность без содержимого ──────────────────────

    /**
     * Свободные поля профиля (место, аллергии, заметки) читаются и
     * расшифровываются, но в агрегат попадают только счётчики: содержимое
     * в промпт не уходит.
     */
    @Test
    void profileFillCountsFieldsWithoutTheirContent() {
        String encryptedPlace = "0123456789abcdef:CCCCCCCCCCCCCCCC:DDDDDDDDDDDDDDDD";
        String encryptedAllergies = "0123456789abcdef:EEEEEEEEEEEEEEEE:FFFFFFFFFFFFFFFF";
        String encryptedNotes = "0123456789abcdef:GGGGGGGGGGGGGGGG:HHHHHHHHHHHHHHHH";

        when(crypto.decrypt(encryptedPlace)).thenReturn("Москва");
        when(crypto.decrypt(encryptedAllergies)).thenReturn("пенициллин");
        when(crypto.decrypt(encryptedNotes)).thenReturn("Иван Петров, +7 999 123-45-67");

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(),
                List.of(
                        profile(ONE, null, encryptedPlace, encryptedAllergies, encryptedNotes),
                        profile(TWO, null, null, "  ", null)
                ),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(1, aggregates.profileFill().filled(), "заполнен только профиль первого");
        assertEquals(1, aggregates.profileFill().place());
        assertEquals(1, aggregates.profileFill().allergies());
        assertEquals(1, aggregates.profileFill().notes());
        assertEquals(0, aggregates.profileFill().age(), "возраст не заполнен ни у кого");

        // «Иван Петров» и телефон остались в расшифрованном значении и в
        // агрегат не попали: строковых полей содержимого в записи нет.
        String aggregateText = aggregates.toString();
        assertFalse(aggregateText.contains("Москва"), "город в агрегатах не хранится");
        assertFalse(aggregateText.contains("пенициллин"), "аллергии в агрегатах не хранятся");
        assertFalse(aggregateText.contains("Иван Петров"), "заметки в агрегатах не хранятся");
        assertFalse(aggregateText.contains("123-45-67"), "телефон в агрегатах не хранится");
    }

    // ── Заболевания ─────────────────────────────────────────────────

    @Test
    void diseasesAreNormalizedAndCountedByPatients() {
        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(),
                List.of(),
                List.of(
                        disease(ONE, "Гипертония"),
                        disease(TWO, "гипертония "),
                        disease(TWO, "Диабет 2 типа"),
                        disease(THREE, "  ДИАБЕТ 2 ТИПА ")
                ),
                TODAY,
                crypto
        );

        assertEquals(2, aggregates.diseaseVariants(), "регистр и пробелы не создают ярлык");
        assertEquals(4, aggregates.diseaseMentions(), "четыре пары «пациент × ярлык»");
        assertEquals(List.of(
                new PatientAggregator.DiseaseCount("гипертония", 2),
                new PatientAggregator.DiseaseCount("диабет 2 типа", 2)
        ), aggregates.diseases(), "сортировка: частота, затем алфавит");
    }

    @Test
    void tooManyDiseasesAreCutToTop() {
        List<PatientDiseaseRow> rows = new ArrayList<>();

        for (int index = 0; index < PatientAggregator.MAX_DISEASES + 5; index++) {
            rows.add(disease(ONE, "болезнь " + index));
        }

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(), List.of(), rows, TODAY, crypto
        );

        assertEquals(PatientAggregator.MAX_DISEASES, aggregates.diseases().size(),
                "промпт не раздувается: в агрегатах только топ-10");
        assertEquals(PatientAggregator.MAX_DISEASES + 5, aggregates.diseaseVariants(),
                "общее число ярлыков сохраняется отдельным счётчиком");
    }

    @Test
    void encryptedDiseaseIsDecryptedAndUndecryptableIsSkipped() {
        String encrypted = "0123456789abcdef:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBB";
        when(crypto.decrypt(encrypted)).thenReturn("Астма");
        when(crypto.decrypt("fedcba9876543210:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBB"))
                .thenReturn(null);

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(),
                List.of(),
                List.of(
                        disease(ONE, encrypted),
                        disease(TWO, "fedcba9876543210:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBB")
                ),
                TODAY,
                crypto
        );

        assertEquals(List.of(new PatientAggregator.DiseaseCount("астма", 1)), aggregates.diseases(),
                "нечитаемый шифротекст не считается ярлыком заболевания");
    }

    @Test
    void plainValuesDoNotTouchCrypto() {
        PatientAggregator.aggregate(
                List.of(),
                List.of(profile(ONE, "45", "Москва", "нет", "нет")),
                List.of(disease(TWO, "Гастрит")),
                TODAY,
                crypto
        );

        verify(crypto, never()).decrypt(anyString());
    }

    @Test
    void emptyDataGivesEmptyAggregates() {
        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(null, null, null, TODAY, crypto);

        assertEquals(0, aggregates.patients());
        assertTrue(aggregates.ageGroups().isEmpty());
        assertTrue(aggregates.diseases().isEmpty());
        assertEquals(0, aggregates.profileFill().filled());
        assertTrue(aggregates.isThin(), "нулевая выборка — это «данных мало»");
    }

    @Test
    void diseaseLabelIsNullOrNormalized() {
        assertNull(PatientAggregator.diseaseLabel(null, crypto));
        assertNull(PatientAggregator.diseaseLabel(disease(ONE, "   "), crypto));
        assertEquals("гипертония", PatientAggregator.diseaseLabel(disease(ONE, " Гипертония "), crypto));
        assertEquals("елка", PatientAggregator.diseaseLabel(disease(ONE, "Ёлка"), crypto),
                "«ё» приводится к «е», как в остальных сравнениях аналитики");
    }

    // ── Служебное ───────────────────────────────────────────────────

    private static PatientBirthdayRow birthday(UUID patientId, LocalDate birthday) {
        return new PatientBirthdayRow(patientId, birthday);
    }

    private static PatientDiseaseRow disease(UUID patientId, String disease) {
        return new PatientDiseaseRow(patientId, disease);
    }

    private static PatientProfileRow profile(
            UUID patientId,
            String age,
            String place,
            String allergies,
            String notes
    ) {
        return new PatientProfileRow(patientId, age, place, allergies, notes);
    }
}
