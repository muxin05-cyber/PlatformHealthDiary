package org.backend.dto;

import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * Профиль пациента в том виде, в котором его ждёт мобильный клиент.
 * updatedAt — epoch millis (как в клиенте).
 *
 * <h2>PUT — частичный</h2>
 *
 * Поля намеренно без инициализаторов ({@code null} по умолчанию): в теле
 * {@code PUT /api/profile} отсутствующее поле и {@code null} означают «не
 * менять», пустая строка — «очистить», пустой массив — «очистить список».
 * С инициализаторами {@code ""}/{@code new ArrayList<>()} Jackson при
 * отсутствии поля в запросе оставлял значение по умолчанию, и частичный
 * {@code PUT} (например, только имя) стирал болезни, лекарства и текст
 * профиля. Ответы {@code GET}/{@code PUT} по-прежнему отдают текстовые
 * поля строкой (а не {@code null}) — значения подставляет
 * {@link org.backend.service.ProfileService}.
 */
@Data
public class ProfileDto {
    private UUID accountId;
    private String firstName;
    private String secondName;
    private String age;
    private String placeOfInhabit;
    private List<String> chronicDiseases;
    private String allergies;
    private List<MedicationDto> medications;
    private String healthNotes;
    private String photoBase64;
    private long updatedAt;
}
