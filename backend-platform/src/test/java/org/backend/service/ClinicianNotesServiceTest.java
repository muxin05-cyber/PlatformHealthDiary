package org.backend.service;

import org.backend.dto.ClinicianNoteDto;
import org.backend.dto.ClinicianNotesDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Заметки врача и дата приёма (v194, v197): границы доступа, шифрование,
 * пустой текст и разбор даты.
 *
 * Тест без Spring и без БД. Отдельно проверяется то, что легко сломать
 * незаметно: выборка и удаление всегда идут парой (аккаунт врача, пациент),
 * пустой текст не доходит до INSERT, а дата приёма уходит в колонку
 * {@code next_visit_date} заметки как {@code null}, а не пустой строкой.
 */
class ClinicianNotesServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ACCOUNT = UUID.fromString("99999999-9999-9999-9999-999999999999");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID NOTE = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private static final OffsetDateTime CREATED_AT =
            OffsetDateTime.parse("2026-10-30T12:30:00+03:00");

    /** Дата приёма в заметке (v197): приходит вместе с текстом. */
    private static final LocalDate VISIT_DATE = LocalDate.parse("2026-11-12");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CryptoService crypto = mock(CryptoService.class);
    private final ClinicianService clinicians = mock(ClinicianService.class);

    /**
     * Лента кабинета (миграция 31): {@code addNote} пишет в неё событие
     * {@code note_added}. Здесь она mock — событие проверяется отдельно
     * (см. {@link #addNoteWritesHistoryEvent}), а не через SQL.
     */
    private final ClinicianHistoryService history = mock(ClinicianHistoryService.class);

    private final ClinicianNotesService service =
            new ClinicianNotesService(jdbc, crypto, clinicians, history, mock(ClinicianPatientLinks.class));

    @BeforeEach
    void cipher() {
        when(crypto.encrypt(anyString())).thenAnswer(call -> "enc:" + call.getArgument(0));
        when(crypto.decryptOrNull(anyString())).thenAnswer(call -> {
            String value = call.getArgument(0);
            return value != null && value.startsWith("enc:") ? value.substring(4) : null;
        });
    }

    // ── Чтение ──────────────────────────────────────────────────────

    /**
     * Список заметок: параметры запроса — аккаунт врача и пациент, текст
     * расшифрован, дата приёма — строкой, дата в заметке — из своей колонки.
     */
    @Test
    void notesAreScopedToClinicianAndDecrypted() throws Exception {
        List<Object> args = new ArrayList<>();

        doAnswer(call -> {
            args.add(call.getArgument(2));
            args.add(call.getArgument(3));
            RowCallbackHandler handler = call.getArgument(1);
            handler.processRow(noteRow("enc:Жалобы на головную боль", null));
            handler.processRow(noteRow("enc:Направлен на МРТ", VISIT_DATE));
            return null;
        }).when(jdbc).query(anyString(), ArgumentMatchers.<RowCallbackHandler>any(), any(), any());

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<LocalDate>>any(), any(), any()))
                .thenReturn(List.of(LocalDate.parse("2026-11-05")));

        ClinicianNotesDto result = service.notes(ACCOUNT, PATIENT);

        assertEquals(ACCOUNT, args.get(0), "Выборка ограничена текущим врачом");
        assertEquals(PATIENT, args.get(1));
        assertEquals(2, result.notes().size());
        assertEquals("Жалобы на головную боль", result.notes().get(0).text());
        assertEquals(CREATED_AT, result.notes().get(0).createdAt());
        assertNull(result.notes().get(0).nextVisitDate(), "Дата в первой заметке не указана");
        assertEquals(VISIT_DATE, result.notes().get(1).nextVisitDate());
        assertEquals("2026-11-05", result.nextVisitDate());
    }

    /** Незашифрованная заметка не превращается в пустую строку в ответе. */
    @Test
    void undecryptableNoteIsSkipped() throws Exception {
        doAnswer(call -> {
            RowCallbackHandler handler = call.getArgument(1);
            handler.processRow(noteRow("enc:Жалобы", null));
            handler.processRow(noteRow("мусор-не-шифротекст", null));
            return null;
        }).when(jdbc).query(anyString(), ArgumentMatchers.<RowCallbackHandler>any(), any(), any());

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<LocalDate>>any(), any(), any()))
                .thenReturn(List.of());

        ClinicianNotesDto result = service.notes(ACCOUNT, PATIENT);

        assertEquals(1, result.notes().size(), "Битая запись не показывается пустой заметкой");
        assertNull(result.nextVisitDate());
    }

    /** Пациента нет — 404 до любого чтения заметок. */
    @Test
    void notesForMissingPatientAreNotFound() {
        doThrow(ApiErrors.notFound("Пациент не найден"))
                .when(clinicians).requirePatient(PATIENT);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.notes(ACCOUNT, PATIENT)
        );

        assertEquals(404, error.status().value());
        verify(jdbc, never()).query(anyString(), ArgumentMatchers.<RowCallbackHandler>any(), any(), any());
    }

    // ── Добавление ──────────────────────────────────────────────────

    /** Пустой и пробельный текст — 400, INSERT не выполняется. */
    @Test
    void emptyTextIsBadRequest() {
        for (String empty : new String[]{null, "", "   ", "\n\t"}) {
            ApiException error = assertThrows(
                    ApiException.class,
                    () -> service.addNote(ACCOUNT, PATIENT, empty, null),
                    "текст: " + empty
            );
            assertEquals(400, error.status().value());
        }

        verify(jdbc, never()).query(anyString(), ArgumentMatchers.<RowMapper<ClinicianNoteDto>>any(),
                any(), any(), any(), any());
    }

    /** Слишком длинный текст — 400: локальный кэш не должен раздуваться. */
    @Test
    void tooLongTextIsBadRequest() {
        String text = "я".repeat(ClinicianNotesService.MAX_NOTE_LENGTH + 1);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.addNote(ACCOUNT, PATIENT, text, null)
        );

        assertEquals(400, error.status().value());
        assertTrue(error.message().contains("10000"), error.message());
    }

    /**
     * Добавление: текст обрезается, шифруется, дата приёма уходит в свою
     * колонку; в SQL идут аккаунт, пациент, шифротекст и дата, ответ —
     * серверные id, created_at и дата приёма.
     */
    @Test
    void addNoteTrimsAndEncrypts() {
        List<Object> args = new ArrayList<>();

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<ClinicianNoteDto>>any(),
                any(), any(), any(), any()))
                .thenAnswer(call -> {
                    args.add(call.getArgument(2));
                    args.add(call.getArgument(3));
                    args.add(call.getArgument(4));
                    args.add(call.getArgument(5));
                    RowMapper<?> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(createdRow(VISIT_DATE), 0));
                });

        ClinicianNoteDto note = service.addNote(ACCOUNT, PATIENT, "  Контроль через месяц  ", "2026-11-12");

        assertEquals(ACCOUNT, args.get(0));
        assertEquals(PATIENT, args.get(1));
        assertEquals("enc:Контроль через месяц", args.get(2), "Текст зашифрован");
        assertEquals(VISIT_DATE, args.get(3), "Дата приёма — отдельным параметром");
        assertEquals(NOTE, note.id());
        assertEquals("Контроль через месяц", note.text());
        assertEquals(CREATED_AT, note.createdAt());
        assertEquals(VISIT_DATE, note.nextVisitDate());
    }

    /** Дата не указана: в колонку уходит null, а не пустая строка. */
    @Test
    void addNoteWithoutVisitDateWritesNull() {
        List<Object> args = new ArrayList<>();

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<ClinicianNoteDto>>any(),
                any(), any(), any(), any()))
                .thenAnswer(call -> {
                    args.add(call.getArgument(5));
                    RowMapper<?> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(createdRow(null), 0));
                });

        ClinicianNoteDto note = service.addNote(ACCOUNT, PATIENT, "Без даты", "  ");

        assertNull(args.get(0), "Пустая дата — NULL в колонке next_visit_date");
        assertNull(note.nextVisitDate(), "В ответе — null, если дата не указана");
    }

    /**
     * Заметка пишет событие в ленту кабинета (миграция 31): в событие уходит
     * только пациент и id заметки, текст — никогда (он остаётся только в
     * {@code body_encrypted}). Рассылка «всем, у кого пациент в «моих»» —
     * забота {@link ClinicianHistoryService}, поэтому здесь проверяется
     * только факт вызова.
     */
    @Test
    void addNoteWritesHistoryEvent() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<ClinicianNoteDto>>any(),
                any(), any(), any(), any()))
                .thenAnswer(call -> {
                    RowMapper<?> mapper = call.getArgument(1);
                    return List.of(mapper.mapRow(createdRow(null), 0));
                });

        ClinicianNoteDto note = service.addNote(ACCOUNT, PATIENT, "  Контроль через месяц  ", null);

        verify(history).recordNoteAdded(PATIENT, NOTE);
        assertEquals("Контроль через месяц", note.text());
    }

    /** Кривой формат даты в заметке — 400, INSERT не выполняется. */
    @Test
    void addNoteWithInvalidVisitDateIsBadRequest() {
        for (String invalid : new String[]{"12.11.2026", "2026-13-01", "завтра", "2026-11-12T10:00"}) {
            ApiException error = assertThrows(
                    ApiException.class,
                    () -> service.addNote(ACCOUNT, PATIENT, "Текст", invalid),
                    "дата: " + invalid
            );
            assertEquals(400, error.status().value());
        }

        verify(jdbc, never()).query(anyString(), ArgumentMatchers.<RowMapper<ClinicianNoteDto>>any(),
                any(), any(), any(), any());
    }

    /** Нет пациента — 404, INSERT не выполняется. */
    @Test
    void addNoteForMissingPatientIsNotFound() {
        doThrow(ApiErrors.notFound("Пациент не найден"))
                .when(clinicians).requirePatient(PATIENT);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.addNote(ACCOUNT, PATIENT, "Текст", null)
        );

        assertEquals(404, error.status().value());
    }

    // ── Удаление ────────────────────────────────────────────────────

    /**
     * Удаление ограничено тремя параметрами: id заметки, аккаунт врача и
     * пациент. Чужой врач не может удалить заметку, даже зная её id.
     */
    @Test
    void deleteIsScopedToClinicianAndPatient() {
        when(jdbc.update(anyString(), any(), any(), any())).thenReturn(1);

        service.deleteNote(ACCOUNT, PATIENT, NOTE);

        verify(jdbc).update(anyString(), ArgumentMatchers.eq(NOTE),
                ArgumentMatchers.eq(ACCOUNT), ArgumentMatchers.eq(PATIENT));
    }

    /** Ничего не удалено (чужая или уже удалённая) — 404. */
    @Test
    void deleteMissingNoteIsNotFound() {
        when(jdbc.update(anyString(), any(), any(), any())).thenReturn(0);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.deleteNote(OTHER_ACCOUNT, PATIENT, NOTE)
        );

        assertEquals(404, error.status().value());
    }

    // ── Следующий приём ─────────────────────────────────────────────

    /** Дата сохраняется строкой ISO и возвращается; null очищает дату. */
    @Test
    void putVisitSavesAndClearsDate() {
        List<Object> args = new ArrayList<>();

        when(jdbc.update(anyString(), any(), any(), any())).thenAnswer(call -> {
            // args[0] — SQL, дальше параметры: аккаунт, пациент, дата.
            args.add(call.getArgument(3));
            return 1;
        });

        LocalDate saved = service.putVisit(ACCOUNT, PATIENT, " 2026-11-05 ");
        LocalDate cleared = service.putVisit(ACCOUNT, PATIENT, null);

        assertEquals(LocalDate.parse("2026-11-05"), saved);
        assertNull(cleared);
        assertEquals(LocalDate.parse("2026-11-05"), args.get(0), "Первый PUT пишет дату");
        assertNull(args.get(1), "Очистка — NULL в колонке date, а не пустая строка");
    }

    /** Кривой формат даты — 400, а не 500 и не молчаливая запись. */
    @Test
    void invalidVisitDateIsBadRequest() {
        for (String invalid : new String[]{"05.11.2026", "2026-13-01", "завтра", "2026-11-05T10:00"}) {
            ApiException error = assertThrows(
                    ApiException.class,
                    () -> service.putVisit(ACCOUNT, PATIENT, invalid),
                    "дата: " + invalid
            );
            assertEquals(400, error.status().value());
        }

        verify(jdbc, never()).update(anyString(), any(), any(), any());
    }

    /** Нет пациента — 404, таблица не трогается. */
    @Test
    void putVisitForMissingPatientIsNotFound() {
        doThrow(ApiErrors.notFound("Пациент не найден"))
                .when(clinicians).requirePatient(PATIENT);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.putVisit(ACCOUNT, PATIENT, "2026-11-05")
        );

        assertEquals(404, error.status().value());
        verify(jdbc, never()).update(anyString(), any(), any(), any());
    }

    /** Разбор даты: пусто — null, ISO — дата, мусор — 400. */
    @Test
    void parsesVisitDateOnlyAsIso() {
        assertNull(ClinicianNotesService.parseVisitDate(null));
        assertNull(ClinicianNotesService.parseVisitDate("   "));
        assertEquals(LocalDate.parse("2026-11-05"), ClinicianNotesService.parseVisitDate("2026-11-05"));
        assertThrows(ApiException.class,
                () -> ClinicianNotesService.parseVisitDate("11/05/2026"));
    }

    // ── Строки результата ───────────────────────────────────────────

    private static ResultSet noteRow(String body, LocalDate visitDate) {
        ResultSet rs = mock(ResultSet.class);

        try {
            when(rs.getObject("id", UUID.class)).thenReturn(NOTE);
            when(rs.getString("body_encrypted")).thenReturn(body);
            when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(CREATED_AT);
            when(rs.getObject("next_visit_date", LocalDate.class)).thenReturn(visitDate);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        return rs;
    }

    private static ResultSet createdRow(LocalDate visitDate) {
        ResultSet rs = mock(ResultSet.class);

        try {
            when(rs.getObject("id", UUID.class)).thenReturn(NOTE);
            when(rs.getObject("created_at", OffsetDateTime.class)).thenReturn(CREATED_AT);
            when(rs.getObject("next_visit_date", LocalDate.class)).thenReturn(visitDate);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        return rs;
    }
}
