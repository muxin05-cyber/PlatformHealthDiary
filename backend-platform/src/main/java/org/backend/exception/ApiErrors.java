package org.backend.exception;

import org.springframework.http.HttpStatus;

/**
 * Единые фабрики ошибок API и словарь самых частых текстов (волна 2a,
 * тип исключения — волна 2d, {@code docs/backend-refactor-plan.md}, §2.2).
 *
 * <p><b>Поведение не меняется.</b> Каждая фабрика описывает ровно тот же
 * отказ, что раньше создавался на месте: тот же HTTP-код и тот же текст
 * причины. С волны 2d фабрики возвращают {@link ApiException} с
 * {@link ApiError} вместо {@code ResponseStatusException};
 * {@link GlobalExceptionHandler} превращает его в {@code {"error":"…"}},
 * поэтому JSON-контракт клиента не затронут.
 *
 * <p>Зачем: код ответа, машинный код и текст в одном месте, тексты-контракты
 * можно переиспользовать и проверять тестами, а сервисы больше не создают
 * исключение вручную каждый раз. {@link ApiError#code()}
 * сейчас {@code null} у всех фабрик: наружу уходит только текст, формат
 * ответа менять нельзя до v2 API.
 *
 * <p><b>Тексты — контракт.</b> Менять их нельзя: мобильный клиент и
 * конструктор показывают их пользователю как есть. Тексты, различающиеся
 * по смыслу (например, «Опрос в архиве: публикация недоступна» и
 * «Опрос в архиве: редактирование недоступно»), <b>не</b> унифицируются:
 * общий префикс из аудита — не повод менять хвост сообщения.
 */
public final class ApiErrors {

    // ── Словарь частых текстов: дословно часть контракта ────────────

    /** 404: строки шаблона опроса нет. */
    public static final String SURVEY_NOT_FOUND = "Опрос не найден";

    /**
     * 404: прохождения опроса нет или оно чужое (неразличимы намеренно):
     * по коду ответа нельзя перебирать идентификаторы чужих прохождений.
     */
    public static final String SURVEY_INSTANCE_NOT_FOUND = "Прохождение не найдено";

    /** 403: шаблон принадлежит другому аккаунту. */
    public static final String FOREIGN_SURVEY = "Чужой опрос";

    /** 403: {@code userId}/{@code accountId} из запроса не совпал с токеном. */
    public static final String FOREIGN_ACCOUNT = "Чужой аккаунт";

    /** 404: пациента с таким идентификатором нет. */
    public static final String PATIENT_NOT_FOUND = "Пациент не найден";

    /**
     * 403: пациент существует, но к врачу не привязан — его нет ни в «моих
     * пациентах», ни в назначениях/прохождениях этого врача.
     *
     * <p>Отдельный текст, а не {@link #PATIENT_NOT_FOUND}: 404 говорит «такого
     * пациента нет», а здесь объект есть и просто не принадлежит этому врачу —
     * по коду ответа клиент различает «опечатка в id» и «не тот кабинет».
     */
    public static final String FOREIGN_PATIENT = "Чужой пациент";

    /**
     * 404: вопроса с таким кодом нет в последней опубликованной версии опроса.
     *
     * <p>Тот же текст, что у рантайма прохождения ({@code SurveyService}),
     * когда в запросе ответа пришёл неизвестный вопрос: клиенту не нужно
     * две формулировки одного и того же.
     */
    public static final String QUESTION_NOT_FOUND = "Вопрос не найден";

    /** 404: код доступа не существует, отозван, просрочен или исчерпан. */
    public static final String ACCESS_CODE_INVALID = "Код доступа недействителен";

    /** 404: документа базы знаний нет или он чужой (неразличимы намеренно). */
    public static final String DOCUMENT_NOT_FOUND = "Документ не найден";

    /**
     * 404: уведомления пациента нет или оно чужое (неразличимы намеренно):
     * по коду ответа нельзя перебирать идентификаторы чужих уведомлений.
     */
    public static final String NOTIFICATION_NOT_FOUND = "Уведомление не найдено";

    /** 403: владелец шаблона обнулён ({@code created_by_account_id = NULL}). */
    public static final String SURVEY_NO_OWNER =
            "У опроса нет владельца: редактирование и выдача доступны только через администратора";

    /**
     * 409/403: у опроса нет опубликованной версии.
     *
     * Хвост текста зависит от операции и сохранён дословно: у пациента —
     * «…и недоступен для прохождения», у врача — «…— заполнить на приёме
     * нельзя», при вводе кода — просто «Опрос ещё не опубликован».
     */
    public static final String SURVEY_NOT_PUBLISHED = "Опрос ещё не опубликован";

    /** 403: пациент пытается взять неопубликованный опрос. */
    public static final String SURVEY_NOT_PUBLISHED_FOR_TAKE =
            "Опрос ещё не опубликован и недоступен для прохождения";

    /** 409: врач пытается заполнить неопубликованный опрос на приёме. */
    public static final String SURVEY_NOT_PUBLISHED_FOR_CLINICIAN =
            "Опрос ещё не опубликован — заполнить на приёме нельзя";

    /**
     * 403/409/409: опрос в архиве. Контекст операции входит в текст, поэтому
     * три константы, а не одна: «Опрос в архиве» — только общий префикс.
     */
    public static final String SURVEY_ARCHIVED_FOR_CLINICIAN =
            "Опрос в архиве — заполнить на приёме нельзя";

    /** 409: публикация архивного опроса запрещена. */
    public static final String SURVEY_ARCHIVED_PUBLISH = "Опрос в архиве: публикация недоступна";

    /** 409: сохранение черновика архивного опроса запрещено. */
    public static final String SURVEY_ARCHIVED_EDIT = "Опрос в архиве: редактирование недоступно";

    /**
     * 403: публичный опрос может создавать, сохранять и публиковать только
     * кабинет (clinician / survey_architect / admin).
     *
     * <p>Текст объясняет пациенту, что выбрать вместо «Публичного»: подписи
     * уровней те же, что в интерфейсе ({@code AccessLevel#label()}). Раньше
     * константа жила в {@code ConstructorSurveyService}, теперь ею пользуются
     * сменившие место правила (сохранение уровня — guard, публикация —
     * {@code SurveyPublicationService}); текст не менялся.
     */
    public static final String SURVEY_PUBLIC_FORBIDDEN =
            "Опрос с доступом «Публичный» может создавать и публиковать только врач. "
                    + "Выберите «Закрытый» — такой опрос доступен вам и тем, кому вы дадите код";

    private ApiErrors() {
    }

    // ── Фабрики: тот же отказ, что и раньше ─────────────────────────

    /** 400 с текстом причины. */
    public static ApiException badRequest(String message) {
        return of(HttpStatus.BAD_REQUEST, message);
    }

    /** 401 с текстом причины. */
    public static ApiException unauthorized(String message) {
        return of(HttpStatus.UNAUTHORIZED, message);
    }

    /** 403 с текстом причины. */
    public static ApiException forbidden(String message) {
        return of(HttpStatus.FORBIDDEN, message);
    }

    /** 404 с текстом причины. */
    public static ApiException notFound(String message) {
        return of(HttpStatus.NOT_FOUND, message);
    }

    /** 409 с текстом причины. */
    public static ApiException conflict(String message) {
        return of(HttpStatus.CONFLICT, message);
    }

    /** 410 с текстом причины. */
    public static ApiException gone(String message) {
        return of(HttpStatus.GONE, message);
    }

    /** 412 с текстом причины: устаревшая версия ресурса ({@code If-Match}). */
    public static ApiException preconditionFailed(String message) {
        return of(HttpStatus.PRECONDITION_FAILED, message);
    }

    /** 413 с текстом причины: тело/файл больше допустимого. */
    public static ApiException payloadTooLarge(String message) {
        return of(HttpStatus.PAYLOAD_TOO_LARGE, message);
    }

    /** 415 с текстом причины: тип содержимого не поддерживается. */
    public static ApiException unsupportedMediaType(String message) {
        return of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, message);
    }

    /** 422 с текстом причины: тело разобрано, но не прошло проверку. */
    public static ApiException unprocessableEntity(String message) {
        return of(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    /** 428 с текстом причины: обязательный {@code If-Match} не передан. */
    public static ApiException preconditionRequired(String message) {
        return of(HttpStatus.PRECONDITION_REQUIRED, message);
    }

    /** 500 с текстом причины (для исключений, у которых свой человеческий текст). */
    public static ApiException internal(String message) {
        return of(HttpStatus.INTERNAL_SERVER_ERROR, message);
    }

    /** 503 с текстом причины: внешний сервис (LLM) не настроен/недоступен. */
    public static ApiException serviceUnavailable(String message) {
        return of(HttpStatus.SERVICE_UNAVAILABLE, message);
    }

    /**
     * Любой статус с текстом — для редких кодов, ради которых не заводится
     * отдельная фабрика. Поведение идентично прежнему
     * {@code ResponseStatusException(status, message)}.
     */
    public static ApiException of(HttpStatus status, String message) {
        return of(status, null, message);
    }

    /**
     * Любой статус с машинным кодом и текстом — для отказов, которым код
     * нужен (тесты, будущие доменные исключения). Клиенту уходит только
     * текст: формат {@code {"error": …}} не меняется.
     */
    public static ApiException of(HttpStatus status, String code, String message) {
        return new ApiException(new ApiError(status, code, message));
    }

    /**
     * Статус без текста: {@link GlobalExceptionHandler} подставит общий текст
     * для этого кода — ровно как раньше, когда исключение создавалось без
     * причины.
     */
    public static ApiException of(HttpStatus status) {
        return of(status, null);
    }
}
