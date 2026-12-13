package org.backend.dto;

/**
 * Смена правового статуса документа.
 *
 * Отдельный запрос, а не поле при загрузке: статус ставят осознанно, когда
 * известно происхождение файла. Пустое значение трактуется как ошибка —
 * «не проверено» остаётся состоянием по умолчанию, а не случайным выбором.
 *
 * {@code rightsStatus} принимает и {@code code} справочника
 * {@code surveys.rights_statuses} ({@code not_checked}, {@code permitted},
 * {@code restricted}, {@code public_domain}, {@code unknown}), и его
 * {@code ui_code} ({@code unchecked}, {@code permitted},
 * {@code permission-needed}, {@code public-domain}): конструктор опросов
 * присылает второе значение, а в базе хранится первое. Нормализует сервер
 * ({@code KbDocumentService#updateRights}); поля DTO не меняются, поэтому
 * формат ответа тот же.
 *
 * Права подтверждает администратор, а не автор файла, поэтому эндпоинт закрыт
 * ролью {@code admin}: владелец опроса не может разрешить свой документ к
 * выдаче сам.
 */
public record KbRightsRequestDto(String rightsStatus) {
}
