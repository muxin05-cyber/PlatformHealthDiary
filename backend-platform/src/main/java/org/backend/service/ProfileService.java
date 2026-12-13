package org.backend.service;

import org.backend.dto.MedicationDto;
import org.backend.dto.ProfileDto;
import org.backend.exception.ApiErrors;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

/**
 * Профиль пациента: имя/фамилия — users.users, остальное —
 * users.patient_profiles / patient_diseases / patient_medications.
 *
 * Медицинские и персональные текстовые поля шифруются (AES-256-GCM)
 * перед записью и расшифровываются при чтении.
 *
 * Запись профиля защищена оптимистической блокировкой (F-23): клиент
 * присылает в {@code If-Match} версию, на которой основана правка
 * (это {@code updatedAt} из GET/предыдущего PUT), а сервер отвечает
 * {@code 428}, если версии нет, {@code 412}, если серверная версия
 * новее, и {@code 200} с новой версией, если они совпали. Проверка и
 * запись выполняются в одной транзакции под блокировкой строк
 * ({@code SELECT … FOR UPDATE}), поэтому два устройства, сохранившие
 * одновременно, не теряют правки: второй получает {@code 412}
 * и перечитывает профиль.
 */
@Service
public class ProfileService {

    private final UserRepository userRepository;
    private final PatientProfileRepository patientProfileRepository;
    private final PatientDiseaseRepository patientDiseaseRepository;
    private final PatientMedicationRepository patientMedicationRepository;
    private final PatientResolver patientResolver;
    private final CryptoService crypto;
    private final NameHasher nameHasher;

    public ProfileService(
            UserRepository userRepository,
            PatientProfileRepository patientProfileRepository,
            PatientDiseaseRepository patientDiseaseRepository,
            PatientMedicationRepository patientMedicationRepository,
            PatientResolver patientResolver,
            CryptoService crypto,
            NameHasher nameHasher
    ) {
        this.userRepository = userRepository;
        this.patientProfileRepository = patientProfileRepository;
        this.patientDiseaseRepository = patientDiseaseRepository;
        this.patientMedicationRepository = patientMedicationRepository;
        this.patientResolver = patientResolver;
        this.crypto = crypto;
        this.nameHasher = nameHasher;
    }

    @Transactional(readOnly = true)
    public ProfileDto getProfile(UUID accountId) {
        UUID patientId = patientResolver.resolvePatientId(accountId);

        User user = userRepository.findById(patientId)
                .orElseThrow(() -> ApiErrors.notFound("Профиль не найден"));

        return toDto(accountId, patientId, user);
    }

    /**
     * Сохранение профиля с проверкой версии.
     *
     * Правила (по наличию строки {@code users.patient_profiles}):
     * <ul>
     *   <li>строки нет (первый PUT) — {@code If-Match} не нужен,
     *       профиль создаётся; пришедший заголовок, если он есть,
     *       обязан быть версией (мусор — {@code 400});</li>
     *   <li>строка есть, {@code If-Match} отсутствует/пуст —
     *       {@code 428 Precondition Required}, данные не меняются;</li>
     *   <li>строка есть, {@code If-Match} не разбирается —
     *       {@code 400 Bad Request};</li>
     *   <li>строка есть, серверная версия больше присланной —
     *       {@code 412 Precondition Failed} («Профиль изменён на другом
     *       устройстве»), данные не меняются;</li>
     *   <li>версии равны — запись, {@code updated_at} становится больше
     *       прежнего, в ответе новый {@code updatedAt} и {@code ETag}.</li>
     * </ul>
     *
     * @param ifMatch значение заголовка {@code If-Match} как пришло
     *                (может быть {@code null})
     */
    @Transactional
    public ProfileDto putProfile(UUID accountId, ProfileDto dto, String ifMatch) {
        UUID patientId = patientResolver.resolvePatientId(accountId);

        /*
         * Блокируем строку пользователя: она есть всегда, поэтому это
         * сериализует параллельные сохранения одного пациента. Второй
         * запрос ждёт коммита первого и видит уже созданную строку
         * профиля — гонка двух первых вставок заканчивается корректным
         * 428/412 (у проигравшего нет актуальной версии), а не 500.
         */
        User user = userRepository.findByIdForUpdate(patientId)
                .orElseThrow(() -> ApiErrors.notFound("Профиль не найден"));

        Optional<PatientProfile> existing = patientProfileRepository.findByIdForUpdate(patientId);

        PatientProfile profile;
        long nextVersion;

        if (existing.isPresent()) {
            profile = existing.get();

            long serverVersion = versionOf(profile);
            long clientVersion = requiredVersion(ifMatch);

            if (ProfileVersion.isStale(serverVersion, clientVersion)) {
                throw ApiErrors.preconditionFailed(ProfileVersion.STALE_MESSAGE);
            }

            nextVersion = nextVersionMillis(serverVersion);
        } else {
            /*
             * Первого PUT версия не требует: создавать профиль нечему
             * конфликтовать. Если заголовок всё же пришёл (клиент видел
             * updatedAt = 0 у пустого профиля), он должен быть числом —
             * мусор в заголовке остаётся 400, а не молчаливая запись.
             */
            if (ifMatch != null && !ifMatch.isBlank()) {
                ProfileVersion.parse(ifMatch);
            }

            profile = new PatientProfile();
            profile.setPatientId(patientId);

            nextVersion = nextVersionMillis(0L);
        }

        /*
         * Blind index (§2.6, миграция 28): хэш пишется вместе со значением и
         * по тем же правилам частичного PUT. Имя не пришло или пришло пустым —
         * ни значение, ни хэш не меняются (пустое имя не сохраняется, как и
         * раньше); фамилия пришла пустой строкой — это явная очистка, поэтому
         * хэш становится NULL, а не пустой строкой.
         */
        if (dto.getFirstName() != null && !dto.getFirstName().isBlank()) {
            String firstName = dto.getFirstName().trim();
            user.setName(crypto.encrypt(firstName));
            user.setNameHash(nameHasher.hashOrNull(firstName));
        }
        if (dto.getSecondName() != null) {
            String secondName = dto.getSecondName().trim();
            user.setSurname(crypto.encrypt(secondName));
            user.setSurnameHash(nameHasher.hashOrNull(secondName));
        }
        userRepository.save(user);

        /*
         * Частичный PUT не затирает поля, которых в запросе не было:
         * null в DTO — «поле не пришло», пустая строка — явная очистка.
         * Раньше отсутствующее поле сохранялось как null поверх значения.
         */
        if (dto.getAge() != null) {
            profile.setAge(encryptText(dto.getAge()));
        }
        if (dto.getPlaceOfInhabit() != null) {
            profile.setPlaceOfInhabit(encryptText(dto.getPlaceOfInhabit()));
        }
        if (dto.getAllergies() != null) {
            profile.setAllergies(encryptText(dto.getAllergies()));
        }
        if (dto.getHealthNotes() != null) {
            profile.setHealthNotes(encryptText(dto.getHealthNotes()));
        }
        if (dto.getPhotoBase64() != null) {
            profile.setPhotoBase64(encryptText(dto.getPhotoBase64()));
        }

        /*
         * Версию делаем строго возрастающей: max(now, previous + 1).
         * Обычно это просто now(), но два PUT в одну миллисекунду (или
         * откат часов) иначе дали бы одинаковый updated_at, и клиент не
         * смог бы отличить свою запись от чужой.
         */
        profile.setUpdatedAt(versionInstant(nextVersion));
        patientProfileRepository.save(profile);

        /*
         * Болезни и лекарства переписываем только если поле пришло:
         * частичный PUT (например, только имя) их больше не стирает.
         * Пустой массив — явная очистка списка.
         */
        if (dto.getChronicDiseases() != null) {
            patientDiseaseRepository.deleteByPatientId(patientId);
            for (String disease : dto.getChronicDiseases()) {
                if (disease == null || disease.isBlank()) {
                    continue;
                }
                PatientDisease entity = new PatientDisease();
                entity.setPatientId(patientId);
                entity.setDisease(crypto.encrypt(disease.trim()));
                patientDiseaseRepository.save(entity);
            }
        }

        if (dto.getMedications() != null) {
            patientMedicationRepository.deleteByPatientId(patientId);
            for (MedicationDto medication : dto.getMedications()) {
                if (medication == null || medication.getName() == null || medication.getName().isBlank()) {
                    continue;
                }
                PatientMedication entity = new PatientMedication();
                entity.setPatientId(patientId);
                entity.setName(crypto.encrypt(medication.getName().trim()));
                entity.setDosage(crypto.encryptOrNull(medication.getDosage()));
                entity.setFrequency(crypto.encryptOrNull(medication.getFrequency()));
                patientMedicationRepository.save(entity);
            }
        }

        return toDto(accountId, patientId, user);
    }

    /**
     * Текст профиля в шифрованном виде: пустая строка — явная очистка
     * поля (null в БД), а не сохранённая пустота.
     */
    private String encryptText(String value) {
        return value.isBlank() ? null : crypto.encrypt(value);
    }

    /**
     * Обязательный {@code If-Match} для существующего профиля:
     * нет заголовка — {@code 428}, мусор — {@code 400}
     * (исключение разбора обрабатывает GlobalExceptionHandler).
     */
    private long requiredVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw ApiErrors.preconditionRequired(ProfileVersion.MISSING_MESSAGE);
        }

        return ProfileVersion.parse(ifMatch).toEpochMilli();
    }

    private static long versionOf(PatientProfile profile) {
        return profile.getUpdatedAt() != null
                ? profile.getUpdatedAt().toInstant().toEpochMilli()
                : 0L;
    }

    /**
     * Следующая версия профиля: текущее время, но строго больше
     * предыдущей и не меньше 1 (0 означает «профиля нет»).
     */
    private static long nextVersionMillis(long previousVersion) {
        long now = Instant.now().toEpochMilli();

        return Math.max(now, Math.max(previousVersion + 1, 1L));
    }

    /**
     * {@code updated_at} из epoch millis в UTC: при чтении обратно
     * {@code toEpochMilli()} даёт ровно ту же версию, что ушла в ETag.
     */
    private static OffsetDateTime versionInstant(long epochMillis) {
        return OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC);
    }

    private ProfileDto toDto(UUID accountId, UUID patientId, User user) {
        ProfileDto dto = new ProfileDto();
        dto.setAccountId(accountId);

        String firstName = crypto.decryptOrNull(user.getName());
        String secondName = crypto.decryptOrNull(user.getSurname());
        dto.setFirstName(firstName == null ? "" : firstName);
        dto.setSecondName(secondName == null ? "" : secondName);

        /*
         * Пустые значения по умолчанию нужны здесь, а не инициализаторами
         * DTO: в DTO null означает «поле не пришло в PUT», а ответ GET/PUT
         * обязан отдавать текст строкой, а не null — иначе клиент
         * (Kotlin-модель с non-null String) не прочитает профиль.
         */
        dto.setAge("");
        dto.setPlaceOfInhabit("");
        dto.setAllergies("");
        dto.setHealthNotes("");

        patientProfileRepository.findById(patientId).ifPresent(profile -> {
            String age = crypto.decryptOrNull(profile.getAge());
            String place = crypto.decryptOrNull(profile.getPlaceOfInhabit());
            String allergies = crypto.decryptOrNull(profile.getAllergies());
            String notes = crypto.decryptOrNull(profile.getHealthNotes());

            dto.setAge(age == null ? "" : age);
            dto.setPlaceOfInhabit(place == null ? "" : place);
            dto.setAllergies(allergies == null ? "" : allergies);
            dto.setHealthNotes(notes == null ? "" : notes);
            dto.setPhotoBase64(crypto.decryptOrNull(profile.getPhotoBase64()));
            dto.setUpdatedAt(profile.getUpdatedAt() != null
                    ? profile.getUpdatedAt().toInstant().toEpochMilli()
                    : 0L);
        });

        dto.setChronicDiseases(patientDiseaseRepository.findByPatientId(patientId).stream()
                .map(disease -> crypto.decrypt(disease.getDisease()))
                .toList());

        dto.setMedications(patientMedicationRepository.findByPatientId(patientId).stream()
                .map(medication -> new MedicationDto(
                        crypto.decrypt(medication.getName()),
                        crypto.decrypt(medication.getDosage()),
                        crypto.decrypt(medication.getFrequency())
                ))
                .toList());

        return dto;
    }
}
