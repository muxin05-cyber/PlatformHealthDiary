package org.backend.dto;

/**
 * Кто назначил опрос пациенту (поле {@code assignedBy} в
 * {@code GET /api/surveys/mine}).
 *
 * <p>Назначение в {@code surveys.survey_assignments} хранит только аккаунт
 * автора ({@code assigned_by_account_id}, {@code NULL} — автор неизвестен),
 * поэтому вид и подпись выводятся из ролей этого аккаунта:
 *
 * <ul>
 *   <li>{@code clinician} — аккаунт с ролью кабинета (clinician,
 *       survey_architect или admin): опрос назначил врач;</li>
 *   <li>{@code patient} — аккаунт только с ролью пациента: пациент добавил
 *       опрос себе сам (поиск, «добавить себе», ввод кода или публикация
 *       собственного закрытого опроса);</li>
 *   <li>{@code system} — назначение без автора ({@code NULL}) или аккаунт
 *       без узнаваемых ролей: так выглядят старые/импортированные строки.</li>
 * </ul>
 *
 * <p>{@code displayName} заполняется только для врача и только в виде
 * «Фамилия И.О.» из его профиля ({@link org.backend.service.ClinicianProfileService}).
 * Отчества в профиле нет, поэтому инициал один: «Петрова А.». Если профиля
 * нет или ФИО в нём пустое — почта врача, а если и её нет — «Врач».
 * Для {@code patient} и {@code system} подпись {@code null}: пациенту не
 * нужно видеть собственное имя в подписи «вы добавили себе», а аккаунт
 * пациента в этом ответе и так его собственный.
 *
 * @param kind        clinician | patient | system;
 * @param displayName «Фамилия И.О.» для врача, {@code null} в остальных случаях.
 */
public record AssignedByDto(String kind, String displayName) {

    /** Вид «врач». */
    public static final String CLINICIAN = "clinician";

    /** Вид «пациент сам себе». */
    public static final String PATIENT = "patient";

    /** Вид «автор неизвестен». */
    public static final String SYSTEM = "system";

    /** Подпись, когда врач не заполнил профиль и у аккаунта нет почты. */
    public static final String CLINICIAN_FALLBACK = "Врач";

    /** Назначение без автора: старые/импортированные строки. */
    public static AssignedByDto system() {
        return new AssignedByDto(SYSTEM, null);
    }

    /** Пациент добавил опрос себе сам. */
    public static AssignedByDto patient() {
        return new AssignedByDto(PATIENT, null);
    }

    /** Врач назначил опрос; {@code displayName} — «Фамилия И.О.», почта или «Врач». */
    public static AssignedByDto clinician(String displayName) {
        return new AssignedByDto(CLINICIAN, displayName);
    }
}
