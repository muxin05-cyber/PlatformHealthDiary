package org.backend.dto;

import java.util.List;

/**
 * Всё, что врачу нужно на вкладке «Заметки» по одному пациенту: его
 * заметки (новые сверху) и дата следующего приёма. Один запрос вместо
 * двух — вкладка открывается одним обращением, а локальный кэш
 * обновляется атомарно.
 *
 * {@code nextVisitDate} — {@code "YYYY-MM-DD"} или {@code null}, если дата
 * не назначена. Строка, а не объект даты: клиент проверяет её тем же
 * регулярным выражением, что и значение {@code <input type="date">}.
 */
public record ClinicianNotesDto(
        List<ClinicianNoteDto> notes,
        String nextVisitDate
) {
}
