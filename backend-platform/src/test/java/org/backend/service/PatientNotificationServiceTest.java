package org.backend.service;

import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Уведомления пациента: запись при остановке опроса и отметки о прочтении.
 *
 * Тест без Spring и без БД: {@code JdbcTemplate} — mock, {@link PatientResolver}
 * тоже: проверяется собственная логика сервиса — дедупликация адресатов,
 * готовый русский текст, идемпотентность отметок и границы {@code limit}.
 */
class PatientNotificationServiceTest {

    private static final UUID PATIENT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID OTHER_PATIENT = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
    private static final UUID TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PatientResolver resolver = mock(PatientResolver.class);

    private final PatientNotificationService service =
            new PatientNotificationService(jdbc, resolver);

    // ── Запись: остановка опроса ────────────────────────────────────

    /**
     * Fan-out без дублей: один пациент, попавший и в назначение, и в
     * прохождения, получает ОДНУ строку; текст — готовый, по-русски.
     */
    @Test
    void notifySurveyArchivedDedupesRecipientsAndBuildsText() {
        int written = service.notifySurveyArchived(
                List.of(PATIENT, OTHER_PATIENT, PATIENT, OTHER_PATIENT, PATIENT),
                TEMPLATE,
                "Дневник тревоги",
                "Клинически устарел"
        );

        assertEquals(2, written, "пять адресатов, два уникальных");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(contains("INSERT INTO surveys.patient_notifications"), rows.capture());

        assertEquals(2, rows.getValue().size());
        // Порядок — порядок первого появления, поэтому лента предсказуема.
        assertRow(rows.getValue().get(0), PATIENT);
        assertRow(rows.getValue().get(1), OTHER_PATIENT);
    }

    /** Адресатов нет — писать нечего, batchUpdate не вызывается. */
    @Test
    @SuppressWarnings("unchecked")
    void notifySurveyArchivedWithoutRecipientsWritesNothing() {
        assertEquals(0, service.notifySurveyArchived(List.of(), TEMPLATE, "Опрос", "Причина"));

        assertEquals(0, service.notifySurveyArchived(null, TEMPLATE, "Опрос", "Причина"));

        // null внутри списка — не адресат, а не ошибка.
        assertEquals(0, service.notifySurveyArchived(
                java.util.Arrays.asList((UUID) null), TEMPLATE, "Опрос", "Причина"));

        verify(jdbc, never()).batchUpdate(anyString(), any(List.class));
    }

    // ── Отметки о прочтении ─────────────────────────────────────────

    /**
     * Чужое или отсутствующее уведомление — 404 «Уведомление не найдено»:
     * по коду ответа нельзя отличить «нет такого» от «чужое», иначе
     * идентификаторы чужих уведомлений можно перебирать.
     */
    @Test
    void markReadOfForeignNotificationIs404() {
        when(resolver.resolvePatientId(PATIENT)).thenReturn(PATIENT);
        when(jdbc.update(contains("SET read_at = coalesce(read_at, now())"), eq(7L), eq(PATIENT)))
                .thenReturn(0);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.markRead(PATIENT, 7L)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Уведомление не найдено", e.message());
    }

    /** Своё уведомление: UPDATE идёт по паре (id, patient) — чужое не задеть. */
    @Test
    void markReadUpdatesOnlyOwnNotification() {
        when(resolver.resolvePatientId(PATIENT)).thenReturn(PATIENT);
        when(jdbc.update(contains("SET read_at = coalesce(read_at, now())"), eq(7L), eq(PATIENT)))
                .thenReturn(1);

        service.markRead(PATIENT, 7L);

        verify(jdbc).update(contains("WHERE id = ? AND patient_id = ?"), eq(7L), eq(PATIENT));
    }

    /** «Отметить всё прочитанным» трогает только непрочитанные и только свои. */
    @Test
    void markAllReadTouchesOnlyUnreadOwnRows() {
        when(resolver.resolvePatientId(PATIENT)).thenReturn(PATIENT);
        when(jdbc.update(contains("read_at IS NULL"), eq(PATIENT))).thenReturn(3);

        assertEquals(3, service.markAllRead(PATIENT));

        verify(jdbc).update(
                contains("WHERE patient_id = ? AND read_at IS NULL"),
                eq(PATIENT)
        );
    }

    // ── Границы limit ───────────────────────────────────────────────

    /** limit: null → 20, меньше 1 → 1, больше 100 → 100 (без 400). */
    @Test
    void normalizeLimitClampsToContractBounds() {
        assertEquals(20, PatientNotificationService.normalizeLimit(null));
        assertEquals(1, PatientNotificationService.normalizeLimit(0));
        assertEquals(1, PatientNotificationService.normalizeLimit(-7));
        assertEquals(50, PatientNotificationService.normalizeLimit(50));
        assertEquals(100, PatientNotificationService.normalizeLimit(101));
        assertEquals(100, PatientNotificationService.normalizeLimit(10_000));
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Строка уведомления: адресат, шаблон, вид, заголовок, тело, причина. */
    private static void assertRow(Object[] row, UUID patientId) {
        assertEquals(patientId, row[0]);
        assertEquals(TEMPLATE, row[1]);
        assertEquals("survey_archived", row[2]);
        assertEquals("Опрос остановлен", row[3]);
        assertEquals(
                "Врач остановил прохождение опроса «Дневник тревоги». Причина: Клинически устарел",
                row[4]
        );
        assertEquals("Клинически устарел", row[5]);
    }
}
