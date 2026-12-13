package org.backend.service;

import org.backend.dto.MedicationDto;
import org.backend.dto.ProfileDto;
import org.backend.model.PatientDisease;
import org.backend.model.PatientMedication;
import org.backend.model.PatientProfile;
import org.backend.model.User;
import org.backend.repository.PatientDiseaseRepository;
import org.backend.repository.PatientMedicationRepository;
import org.backend.repository.PatientProfileRepository;
import org.backend.repository.UserRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Частичный {@code PUT /api/profile} (DOM-PR1): поле, которого нет в
 * запросе ({@code null} в DTO), значение не затирает, а пустая строка /
 * пустой массив — это явная очистка.
 *
 * Тест без Spring и без БД: репозитории и шифрование — mock-объекты,
 * поэтому проверяется только доменная логика {@link ProfileService}
 * (что именно удаляется и перезаписывается).
 */
class ProfileServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    /** Версия профиля в строке: её клиент присылает в If-Match. */
    private static final long VERSION = 1_730_000_000_123L;

    private final UserRepository users = mock(UserRepository.class);
    private final PatientProfileRepository profiles = mock(PatientProfileRepository.class);
    private final PatientDiseaseRepository diseases = mock(PatientDiseaseRepository.class);
    private final PatientMedicationRepository medications = mock(PatientMedicationRepository.class);
    private final PatientResolver patientResolver = mock(PatientResolver.class);
    private final CryptoService crypto = mock(CryptoService.class);

    private final ProfileService service = new ProfileService(
            users, profiles, diseases, medications, patientResolver, crypto, new NameHasher(crypto)
    );

    /** Строка профиля, которая уже лежит в БД. */
    private final PatientProfile stored = new PatientProfile();

    @BeforeEach
    void setUp() {
        // Шифрование «сквозное»: записанное значение равно прочитанному,
        // поэтому в проверках видны сами данные, а не base64.
        when(crypto.encrypt(anyString())).thenAnswer(call -> call.getArgument(0));
        when(crypto.encryptOrNull(anyString())).thenAnswer(call -> call.getArgument(0));
        when(crypto.decrypt(anyString())).thenAnswer(call -> call.getArgument(0));
        when(crypto.decryptOrNull(anyString())).thenAnswer(call -> call.getArgument(0));

        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);

        User user = new User();
        user.setId(PATIENT);
        user.setName("Имя");
        when(users.findByIdForUpdate(PATIENT)).thenReturn(Optional.of(user));
        when(users.findById(PATIENT)).thenReturn(Optional.of(user));

        stored.setPatientId(PATIENT);
        stored.setAge("40");
        stored.setPlaceOfInhabit("Москва");
        stored.setAllergies("пыль");
        stored.setHealthNotes("заметка");
        stored.setUpdatedAt(OffsetDateTime.ofInstant(
                Instant.ofEpochMilli(VERSION), ZoneOffset.UTC
        ));

        when(profiles.findByIdForUpdate(PATIENT)).thenReturn(Optional.of(stored));
        when(profiles.findById(PATIENT)).thenReturn(Optional.of(stored));

        PatientDisease disease = new PatientDisease();
        disease.setPatientId(PATIENT);
        disease.setDisease("Мигрень");
        when(diseases.findByPatientId(PATIENT)).thenReturn(List.of(disease));

        PatientMedication medication = new PatientMedication();
        medication.setPatientId(PATIENT);
        medication.setName("Магний");
        medication.setDosage("500 мг");
        medication.setFrequency("1 раз в день");
        when(medications.findByPatientId(PATIENT)).thenReturn(List.of(medication));
    }

    /** PUT только с именем не трогает болезни, лекарства и текст профиля. */
    @Test
    void putOnlyFirstNameKeepsDiseasesMedicationsAndText() {
        ProfileDto dto = new ProfileDto();
        dto.setFirstName("Павел");

        ProfileDto saved = service.putProfile(ACCOUNT, dto, String.valueOf(VERSION));

        verify(diseases, never()).deleteByPatientId(any());
        verify(diseases, never()).save(any());
        verify(medications, never()).deleteByPatientId(any());
        verify(medications, never()).save(any());

        assertEquals("Мигрень", saved.getChronicDiseases().get(0));
        assertEquals("Магний", saved.getMedications().get(0).getName());

        assertEquals("40", stored.getAge());
        assertEquals("Москва", stored.getPlaceOfInhabit());
        assertEquals("пыль", stored.getAllergies());
        assertEquals("заметка", stored.getHealthNotes());
    }

    /** Пустой массив — явная очистка списка болезней, лекарства не трогаются. */
    @Test
    void putEmptyDiseaseListClearsDiseases() {
        ProfileDto dto = new ProfileDto();
        dto.setChronicDiseases(List.of());

        service.putProfile(ACCOUNT, dto, String.valueOf(VERSION));

        verify(diseases).deleteByPatientId(PATIENT);
        verify(diseases, never()).save(any());
        verify(medications, never()).deleteByPatientId(any());
    }

    /** Пришедший список болезней перезаписывается целиком. */
    @Test
    void putDiseaseListReplacesDiseases() {
        ProfileDto dto = new ProfileDto();
        dto.setChronicDiseases(List.of("Астма"));

        service.putProfile(ACCOUNT, dto, String.valueOf(VERSION));

        verify(diseases).deleteByPatientId(PATIENT);

        ArgumentCaptor<PatientDisease> captor = ArgumentCaptor.forClass(PatientDisease.class);
        verify(diseases).save(captor.capture());

        assertEquals(PATIENT, captor.getValue().getPatientId());
        assertEquals("Астма", captor.getValue().getDisease());
    }

    /** Пустой массив лекарств — очистка, при отсутствии поля — как было. */
    @Test
    void putMedicationsListReplacesMedications() {
        ProfileDto cleared = new ProfileDto();
        cleared.setMedications(List.of());

        service.putProfile(ACCOUNT, cleared, String.valueOf(VERSION));

        verify(medications).deleteByPatientId(PATIENT);
        verify(medications, never()).save(any());
        verify(diseases, never()).deleteByPatientId(any());

        ProfileDto withItems = new ProfileDto();
        MedicationDto medication = new MedicationDto();
        medication.setName("Магний");
        medication.setDosage("500 мг");
        withItems.setMedications(List.of(medication));

        // Версия для второго PUT — та, что вернул первый, иначе 412.
        service.putProfile(ACCOUNT, withItems, String.valueOf(stored.getUpdatedAt().toInstant().toEpochMilli()));

        verify(medications, times(2)).deleteByPatientId(PATIENT);

        ArgumentCaptor<PatientMedication> captor = ArgumentCaptor.forClass(PatientMedication.class);
        verify(medications).save(captor.capture());

        assertEquals("Магний", captor.getValue().getName());
    }

    /** Пустая строка — очистка поля профиля. */
    @Test
    void putEmptyStringClearsText() {
        ProfileDto dto = new ProfileDto();
        dto.setAge("");

        service.putProfile(ACCOUNT, dto, String.valueOf(VERSION));

        assertNull(stored.getAge());
        assertEquals("Москва", stored.getPlaceOfInhabit());
    }

    /** GET отдаёт текст строкой и списками, а не null: контракт не изменился. */
    @Test
    void getProfileKeepsStringAndListContract() {
        when(profiles.findById(PATIENT)).thenReturn(Optional.empty());

        ProfileDto dto = service.getProfile(ACCOUNT);

        assertEquals("Имя", dto.getFirstName());
        assertEquals("", dto.getSecondName());
        assertEquals("", dto.getAge());
        assertEquals("", dto.getPlaceOfInhabit());
        assertEquals("", dto.getAllergies());
        assertEquals("", dto.getHealthNotes());
        assertNotNull(dto.getChronicDiseases());
        assertNotNull(dto.getMedications());
        assertNull(dto.getPhotoBase64());
    }
}
