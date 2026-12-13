package org.backend.dto;

import lombok.Data;

/**
 * Профиль врача в том виде, в котором его ждёт кабинет конструктора.
 * Поля совпадают с локальным {@code creatorProfile} (localStorage
 * {@code profile_key}: firstName, lastName, profession, position,
 * workplace, city, email, phone, bio, photo), поэтому клиент кладёт ответ
 * API в тот же объект без переименований. {@code updatedAt} — epoch millis,
 * как у профиля пациента.
 *
 * <h2>PUT — частичный</h2>
 *
 * Поля намеренно без инициализаторов ({@code null} по умолчанию): в теле
 * {@code PUT /api/clinician/profile} отсутствующее поле означает «не
 * менять», пустая строка — «очистить». Так браузер, который пришёл из
 * старой версии и знает только часть полей (или прислал лишь фото), не
 * стирает остальной профиль. Ответы {@code GET}/{@code PUT} отдают
 * текстовые поля строкой (пустая строка, а не {@code null}) — значения
 * подставляет {@link org.backend.service.ClinicianProfileService}.
 *
 * Ничего, кроме профиля, здесь нет: пароли, токены и служебные колонки
 * аккаунта наружу не отдаются.
 */
@Data
public class DoctorProfileDto {
    private String firstName;
    private String lastName;
    private String profession;
    private String position;
    private String workplace;
    private String city;
    private String email;
    private String phone;
    private String bio;

    /** Фото — base64 data URL, как {@code creatorProfile.photo}. */
    private String photo;

    private long updatedAt;
}
