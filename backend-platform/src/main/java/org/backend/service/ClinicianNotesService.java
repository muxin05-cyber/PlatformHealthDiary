package org.backend.service;

import org.backend.dto.ClinicianNoteDto;
import org.backend.dto.ClinicianNotesDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.backend.security.CryptoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Заметки врача по пациенту и дата следующего приёма.
 *
 * Заметки личные: выборка, добавление и удаление всегда ограничены парой
 * (текущий врач, пациент). Чужой врач не может ни прочитать, ни удалить
 * заметку — для него её просто нет ({@code 404}), поэтому существование
 * чужих записей не раскрывается.
 *
 * Текст заметки шифруется тем же {@link CryptoService}, что и профиль
 * пациента: в БД открытого клинического текста нет. Пустой текст — это не
 * заметка, а ошибка ввода ({@code 400}); слишком длинный текст тоже
 * отклоняется, чтобы одна вставка не раздувала локальный кэш клиента.
 *
 * Дата приёма — одна на пару (врач, пациент), {@code next_visit_date}.
 * {@code null}/пустая строка убирает дату, кривой формат — {@code 400}.
 *
 * v197: ориентировочная дата следующего приёма приезжает в самой заметке
 * ({@code surveys.clinician_patient_notes.next_visit_date}). Отдельный
 * {@code PUT .../visit} остаётся рабочим для совместимости, но кабинет его
 * больше не вызывает; правила разбора даты у него и у заметки одни и те же.
 *
 * <p>v31: добавление заметки пишет событие {@code note_added} в ленту
 * кабинета ({@link ClinicianHistoryService}) — всем врачам, у кого пациент в
 * «моих». Заметка остаётся личной: в событие уходит только факт и id заметки,
 * а текст остаётся в {@code body_encrypted}.
 */
@Service
public class ClinicianNotesService {

    private static final Logger log = LoggerFactory.getLogger(ClinicianNotesService.class);

    /**
     * Предел длины заметки. Не медицинское ограничение, а защита от
     * случайной вставки мегабайтов: столько же разрешает поле ввода в
     * кабинете (maxlength), поэтому расхождения между UI и API нет.
     */
    static final int MAX_NOTE_LENGTH = 10_000;

    static final String EMPTY_TEXT_MESSAGE = "Введите текст заметки";

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final ClinicianService clinicians;
    private final ClinicianHistoryService history;

    /**
     * Согласие пациента (миграция 44): заметки и дата приёма — данные
     * пациента, поэтому без подтверждённой связи они отвечают {@code 403}.
     * Это то же правило, что у карточки и прохождений
     * ({@link ClinicianPatientLinks}), и оно действует на чтение, запись и
     * удаление: «скрыть» заметку от постороннего врача значит не отдать её
     * ни на одном из трёх путей.
     */
    private final ClinicianPatientLinks links;

    public ClinicianNotesService(
            JdbcTemplate jdbc,
            CryptoService crypto,
            ClinicianService clinicians,
            ClinicianHistoryService history,
            ClinicianPatientLinks links
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.clinicians = clinicians;
        this.history = history;
        this.links = links;
    }

    /** Заметки текущего врача по пациенту (новые сверху) и дата приёма. */
    @Transactional(readOnly = true)
    public ClinicianNotesDto notes(UUID accountId, UUID patientId) {

        clinicians.requirePatient(patientId);
        links.requireAcceptedLink(accountId, patientId);

        List<ClinicianNoteDto> notes = new ArrayList<>();

        jdbc.query("""
                        SELECT id, body_encrypted, created_at, next_visit_date
                          FROM surveys.clinician_patient_notes
                         WHERE clinician_account_id = ?
                           AND patient_id = ?
                         ORDER BY created_at DESC, id
                        """,
                rs -> {
                    String text = crypto.decryptOrNull(rs.getString("body_encrypted"));

                    /*
                     * Не расшифровалось (другой ключ / битая строка) —
                     * не показываем пустую заметку: пустой текст выглядел
                     * бы как потеря данных. Запись остаётся в БД, факт
                     * пишется в лог.
                     */
                    if (text == null) {
                        log.warn("Заметка врача {} не расшифровалась и пропущена в ответе", rs.getObject("id", UUID.class));
                        return;
                    }

                    notes.add(new ClinicianNoteDto(
                            rs.getObject("id", UUID.class),
                            text,
                            rs.getObject("created_at", OffsetDateTime.class),
                            rs.getObject("next_visit_date", LocalDate.class)
                    ));
                },
                accountId,
                patientId
        );

        return new ClinicianNotesDto(notes, nextVisitDate(accountId, patientId));
    }

    /**
     * Добавить заметку.
     *
     * @param text          текст из тела запроса; обрезается по краям
     * @param nextVisitDate ориентировочная дата следующего приёма в формате
     *                      {@code "YYYY-MM-DD"} или {@code null}/пусто —
     *                      «дата не указана»
     * @return созданная заметка с id, серверной датой и датой приёма
     * @throws ApiException {@code 400} — пустой или слишком
     *                                 длинный текст, кривой формат даты,
     *                                 {@code 404} — нет такого пациента
     */
    @Transactional
    public ClinicianNoteDto addNote(UUID accountId, UUID patientId, String text, String nextVisitDate) {

        clinicians.requirePatient(patientId);
        links.requireAcceptedLink(accountId, patientId);

        String value = text == null ? "" : text.trim();

        if (value.isEmpty()) {
            throw ApiErrors.badRequest(EMPTY_TEXT_MESSAGE);
        }

        if (value.codePointCount(0, value.length()) > MAX_NOTE_LENGTH) {
            throw ApiErrors.badRequest("Заметка длиннее " + MAX_NOTE_LENGTH + " символов");
        }

        LocalDate visit = parseVisitDate(nextVisitDate);

        List<ClinicianNoteDto> created = jdbc.query("""
                        INSERT INTO surveys.clinician_patient_notes (
                                clinician_account_id, patient_id, body_encrypted, next_visit_date
                        ) VALUES (?, ?, ?, ?)
                        RETURNING id, created_at, next_visit_date
                        """,
                (rs, rowNum) -> new ClinicianNoteDto(
                        rs.getObject("id", UUID.class),
                        value,
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("next_visit_date", LocalDate.class)
                ),
                accountId,
                patientId,
                crypto.encrypt(value),
                visit
        );

        if (created.isEmpty()) {
            throw new IllegalStateException("Заметка не создана: INSERT без RETURNING");
        }

        ClinicianNoteDto note = created.get(0);

        /*
         * Событие «добавлена заметка» в ленте кабинета (миграция 31) — каждому
         * врачу, у кого пациент в «моих». Заметка при этом личная: в событие
         * попадает только факт и id заметки, полный текст остаётся в
         * clinician_patient_notes.body_encrypted. Сбой ленты не отменяет
         * заметку.
         */
        history.recordNoteAdded(patientId, note.id());

        return note;
    }

    /**
     * Удалить свою заметку по этому пациенту. Идемпотентности нет:
     * повторное удаление — {@code 404}, как и удаление чужой заметки
     * (чужая и несуществующая с точки зрения этого врача — одно и то же).
     */
    @Transactional
    public void deleteNote(UUID accountId, UUID patientId, UUID noteId) {

        clinicians.requirePatient(patientId);
        links.requireAcceptedLink(accountId, patientId);

        if (noteId == null) {
            throw ApiErrors.notFound("Заметка не найдена");
        }

        int removed = jdbc.update("""
                        DELETE FROM surveys.clinician_patient_notes
                         WHERE id = ?
                           AND clinician_account_id = ?
                           AND patient_id = ?
                        """,
                noteId,
                accountId,
                patientId
        );

        if (removed == 0) {
            throw ApiErrors.notFound("Заметка не найдена");
        }
    }

    /**
     * Назначить или убрать дату следующего приёма.
     *
     * @param date {@code "YYYY-MM-DD"} или {@code null}/пустая строка,
     *             чтобы убрать дату
     * @return дата, которая теперь сохранена ({@code null} — убрана)
     * @throws ApiException {@code 400} — другой формат,
     *                                 {@code 404} — нет такого пациента
     */
    @Transactional
    public LocalDate putVisit(UUID accountId, UUID patientId, String date) {

        clinicians.requirePatient(patientId);
        links.requireAcceptedLink(accountId, patientId);

        LocalDate parsed = parseVisitDate(date);

        /*
         * ON CONFLICT, а не «проверить и вставить»: два быстрых PUT из
         * одной вкладки не должны падать на уникальном ключе пары.
         */
        jdbc.update("""
                        INSERT INTO surveys.clinician_patient_visits (
                                clinician_account_id, patient_id, next_visit_date, updated_at
                        ) VALUES (?, ?, ?, now())
                        ON CONFLICT (clinician_account_id, patient_id) DO UPDATE
                           SET next_visit_date = EXCLUDED.next_visit_date,
                               updated_at = now()
                        """,
                accountId,
                patientId,
                parsed
        );

        return parsed;
    }

    /** Текущая дата приёма; {@code null} — не назначена. */
    @Transactional(readOnly = true)
    public String nextVisitDate(UUID accountId, UUID patientId) {

        List<LocalDate> rows = jdbc.query("""
                        SELECT next_visit_date
                          FROM surveys.clinician_patient_visits
                         WHERE clinician_account_id = ?
                           AND patient_id = ?
                        """,
                (rs, rowNum) -> rs.getObject("next_visit_date", LocalDate.class),
                accountId,
                patientId
        );

        if (rows.isEmpty() || rows.get(0) == null) {
            return null;
        }

        return rows.get(0).toString();
    }

    /**
     * Разбор даты из тела запроса: пусто — {@code null} (убрать),
     * корректная ISO-дата — она же, иначе {@code 400}.
     */
    static LocalDate parseVisitDate(String date) {

        if (date == null || date.isBlank()) {
            return null;
        }

        try {
            return LocalDate.parse(date.trim());
        } catch (DateTimeParseException exception) {
            throw ApiErrors.badRequest("Дата приёма — в формате ГГГГ-ММ-ДД");
        }
    }
}
