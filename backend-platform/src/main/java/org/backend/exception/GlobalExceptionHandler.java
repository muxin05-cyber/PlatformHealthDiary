package org.backend.exception;

import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;

/**
 * Единая точка превращения исключений в {@code {"error": …}}.
 *
 * Наружу уходит только понятный клиенту текст. Текст исключения не
 * отдаётся никогда, кроме случаев, когда он написан нами осознанно
 * (обработчики доменных исключений и {@link ResponseStatusException}
 * с 4xx): раньше {@code RuntimeException} и {@code DataAccessException}
 * отдавали {@code e.getMessage()}, поэтому в тело ответа попадали SQL,
 * имена таблиц и текст ошибки PostgreSQL — а мобильный клиент печатал
 * это пользователю. Полный текст и стек остаются только в логе.
 *
 * Ошибки разбора запроса (битый JSON, отсутствующий или нечисловой
 * параметр, неподдерживаемый метод) — клиентские и получают 4xx с тем
 * же форматом {@code {"error": …}}, а не 500: раньше
 * {@code HttpMessageNotReadableException} попадал в общий обработчик
 * {@code RuntimeException} и превращался в 500. Специальный обработчик
 * побеждает общий всегда: Spring выбирает самый конкретный тип
 * исключения, поэтому порядок объявления методов на выбор не влияет —
 * обработчики 4xx объявлены выше общего только для читаемости.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Общий текст 500: не рассказывает, что именно сломалось внутри. */
    static final String INTERNAL_ERROR = "Внутренняя ошибка сервера";

    /** Общий текст 404 для отсутствующего ресурса. */
    static final String NOT_FOUND = "Не найдено";

    /** Тело запроса не разбирается как JSON или не совпадает с DTO. */
    static final String BAD_JSON = "Некорректный JSON";

    /** Обязательный параметр запроса не передан (к имени добавляется «: имя»). */
    static final String MISSING_PARAMETER = "Не передан обязательный параметр";

    /** Параметр передан, но не приводится к нужному типу (UUID, дата, число). */
    static final String INVALID_PARAMETER = "Неверный формат параметра";

    /** HTTP-метод не поддерживается этим эндпоинтом. */
    static final String METHOD_NOT_ALLOWED = "Метод не поддерживается";

    /** Тело прислано в типе, который эндпоинт не читает. */
    static final String UNSUPPORTED_MEDIA_TYPE = "Неподдерживаемый тип содержимого";

    /** Файл больше лимита multipart: {@code %d} — предел в мегабайтах. */
    static final String FILE_TOO_LARGE =
            "Файл больше допустимого размера: за одну загрузку сервер принимает не больше %d МБ. "
                    + "Уменьшите файл и попробуйте снова";

    /**
     * Предел одной загрузки в мегабайтах.
     *
     * Нужен для текста 413: {@code MaxUploadSizeExceededException} иногда
     * приходит с неизвестным размером ({@code -1}, когда поток оборвался на
     * чтении), и тогда единственный честный источник числа — та же
     * настройка, по которой считает {@code /api/kb/formats}.
     */
    private final long maxUploadMb;

    GlobalExceptionHandler() {
        this(26L);
    }

    @Autowired
    public GlobalExceptionHandler(@Value("${app.kb.max-request-size-mb:26}") long maxUploadMb) {
        this.maxUploadMb = maxUploadMb;
    }

    /**
     * GigaChat не настроен (нет GIGACHAT_AUTH_KEY): 503 с понятным текстом.
     * Стек не пишем и ключ в лог не кладём — сообщение уже самодостаточно.
     */
    @ExceptionHandler(LlmNotConfiguredException.class)
    public ResponseEntity<ErrorResponse> handleLlmNotConfigured(LlmNotConfiguredException e) {
        log.warn("LLM не настроена: {}", e.getMessage());
        return json(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(LlmException.class)
    public ResponseEntity<ErrorResponse> handleLlm(LlmException e) {
        log.error("Ошибка LLM", e);
        return json(HttpStatus.SERVICE_UNAVAILABLE, "Сервис временно недоступен");
    }

    /**
     * {@code If-Match} пришёл, но версией профиля не является
     * (не число, отрицательное, мусор): 400 с понятным текстом.
     * Отсутствие заголовка — не это исключение, а 428 из сервиса.
     */
    @ExceptionHandler(InvalidProfileVersionException.class)
    public ResponseEntity<ErrorResponse> handleInvalidProfileVersion(InvalidProfileVersionException e) {
        log.warn("Битая версия профиля: {}", e.getMessage());
        return json(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    /**
     * Отказы API ({@link ApiException}, волна 2d): статус и текст берутся из
     * {@link ApiError}. Это замена прежней {@link ResponseStatusException}-ветки
     * для кода приложения — ответ тот же: {@code {"error": …}} и тот же
     * HTTP-код. Машинный код ({@link ApiError#code()}) наружу <b>не</b>
     * уходит: формат тела — контракт клиента, менять его можно только в v2.
     */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApi(ApiException e) {
        HttpStatus status = e.status();

        if (status.is5xxServerError()) {
            log.error("Ошибка {}: {}", status.value(), e.message(), e);
        }

        return json(status, e.message());
    }

    /**
     * Осмысленные статусы (401/403/404/409/400) из сервисов.
     *
     * Текст причины — наш (например, «Картинка не найдена»), поэтому он
     * остаётся в ответе: это клиентские 4xx, по ним пользователю есть что
     * прочитать. Для 5xx стек уходит в лог, а текст по-прежнему остаётся
     * человеческим — SQL в причинах этого типа не пишется.
     *
     * <p>После волны 2d код приложения бросает {@link ApiException}
     * (см. {@link #handleApi}), поэтому эта ветка оставлена для совместимости:
     * {@code ResponseStatusException} может прийти от стороннего кода или от
     * механизмов Spring вне нашего слоя сервисов. Ответ у обеих веток
     * одинаковый.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleResponseStatus(ResponseStatusException e) {
        HttpStatus status = HttpStatus.resolve(e.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }

        if (status.is5xxServerError()) {
            log.error("Ошибка {}: {}", status.value(), e.getReason(), e);
        }

        return json(status, e.getReason());
    }

    /**
     * Тело запроса не разбирается: битый JSON, отсутствующее обязательное
     * поле, не тот тип значения. Spring бросает это исключение ещё до
     * вызова метода контроллера, а Jackson дописывает в текст разбор
     * («JSON parse error: Unexpected character …»). Клиенту нужен статус
     * и общий текст: подробности — в лог на уровне {@code debug}.
     *
     * Обработчик объявлен отдельно, а не полагается на общий
     * {@code RuntimeException}: Spring выбирает самый конкретный тип, поэтому
     * это исключение больше не попадает в ветку 500.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException e) {
        log.debug("Тело запроса не разобрано: {}", e.getMessage());
        return json(HttpStatus.BAD_REQUEST, BAD_JSON);
    }

    /**
     * Обязательный {@code @RequestParam} не передан. Раньше такой запрос
     * рендерился стандартным обработчиком Spring (тело
     * {@code {"timestamp":…,"status":400,…}}) — теперь тот же формат
     * {@code {"error": …}} и имя параметра, чтобы клиенту было что исправить.
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(MissingServletRequestParameterException e) {
        log.debug("Не передан обязательный параметр: {}", e.getParameterName());
        return json(HttpStatus.BAD_REQUEST, withParameter(MISSING_PARAMETER, e.getParameterName()));
    }

    /**
     * Параметр есть, но не приводится к типу: {@code userId=мусор} вместо
     * UUID, {@code from=2026-13-01} вместо даты, битый {@code PathVariable}.
     * Это ошибка клиента (400), а не сбой сервера (500).
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        log.debug("Неверный формат параметра {}: значение «{}»", e.getName(), e.getValue());
        return json(HttpStatus.BAD_REQUEST, withParameter(INVALID_PARAMETER, e.getName()));
    }

    /**
     * Метод не поддерживается эндпоинтом (например, {@code POST /api/surveys/today}).
     * Стандартное тело Spring заменяется общим форматом.
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.debug("Метод {} не поддерживается: поддерживаются {}", e.getMethod(), e.getSupportedHttpMethods());
        return json(HttpStatus.METHOD_NOT_ALLOWED, METHOD_NOT_ALLOWED);
    }

    /**
     * {@code Content-Type} тела эндпоинту не подходит (например, {@code text/plain}
     * вместо {@code application/json}). Клиентская ошибка 415 в общем формате.
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException e) {
        log.debug("Тип содержимого не поддерживается: {}", e.getContentType());
        return json(HttpStatus.UNSUPPORTED_MEDIA_TYPE, UNSUPPORTED_MEDIA_TYPE);
    }

    /**
     * Файл больше лимита multipart ({@code spring.servlet.multipart.*}).
     * Исключение бросается до вызова метода контроллера, поэтому раньше
     * оно доходило до общего обработчика {@code RuntimeException} и
     * отдавало 500 «Внутренняя ошибка сервера» — хотя виноват размер
     * файла, то есть клиент. Теперь 413 с пределом в мегабайтах: число
     * берётся из той же настройки, что и лимиты {@code /api/kb/formats},
     * поэтому пользователь видит согласованный предел, а не «сбой сервера».
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        long maxBytes = e.getMaxUploadSize();
        log.warn("Загрузка больше лимита multipart: {} байт", maxBytes);
        return json(HttpStatus.PAYLOAD_TOO_LARGE, tooLargeText(maxBytes));
    }
    /**
     * Проверка параметров метода контроллера (Spring 6.1) не прошла:
     * 400 и первое нарушение в человеческом виде. Классы и пути пакетов
     * в тело не попадают — {@link #firstViolation} их отбрасывает.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> handleMethodValidation(HandlerMethodValidationException e) {
        String violation = firstViolation(e.getAllValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream())
                .map(error -> error.getDefaultMessage())
                .toList());
        log.debug("Параметры не прошли проверку: {}", violation);
        return json(HttpStatus.BAD_REQUEST, violation);
    }

    /**
     * Нарушение ограничений бинов/параметров ({@code jakarta.validation}):
     * тот же 400 с первым нарушением. Провайдера проверки в приложении нет,
     * поэтому ветка нужна на случай, если он появится: иначе исключение
     * ушло бы в общий 500.
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(ConstraintViolationException e) {
        String violation = firstViolation(e.getConstraintViolations().stream()
                .map(item -> item.getMessage())
                .toList());
        log.debug("Ограничение нарушено: {}", violation);
        return json(HttpStatus.BAD_REQUEST, violation);
    }

    /**
     * Ошибки БД: текст исключения содержит SQL и сообщение PostgreSQL
     * (бывает, имена таблиц и значения параметров). Наружу — только общий
     * текст, полный — в лог этого сервера.
     */
    @ExceptionHandler({DataAccessException.class, SQLException.class})
    public ResponseEntity<ErrorResponse> handleDatabase(Exception e) {
        log.error("Ошибка доступа к БД: {}", e.getClass().getName(), e);
        return json(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR);
    }

    /**
     * Отсутствующий ресурс (статический файл, неизвестное отображение).
     * Без обработчика Spring отдавал стандартное тело ошибки, а не
     * {@code {"error": …}}.
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException e) {
        log.debug("Ресурс не найден: {}", e.getResourcePath());
        return json(HttpStatus.NOT_FOUND, NOT_FOUND);
    }

    /**
     * Всё остальное: {@code getMessage()} не отдаём — там бывают SQL,
     * внутренние пути и имена таблиц. Класс и текст — в лог.
     */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ErrorResponse> handleRuntime(RuntimeException e) {
        log.error("Ошибка приложения: {}", e.getClass().getName(), e);
        return json(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR);
    }

    private ResponseEntity<ErrorResponse> json(HttpStatus status, String message) {
        return ResponseEntity
                .status(status)
                // charset явно: без него клиенты, читающие JSON как ISO-8859-1
                // при отсутствии параметра (Windows PowerShell 5.1), ломают
                // кириллицу в тексте ошибки. Тело и так пишется в UTF-8.
                .contentType(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8))
                .body(new ErrorResponse(message == null || message.isBlank()
                        ? defaultText(status)
                        : message));
    }

    /** «Не передан обязательный параметр: userId»; без имени — общая фраза. */
    static String withParameter(String prefix, String name) {
        return name == null || name.isBlank() ? prefix : prefix + ": " + name;
    }

    /**
     * Первое осмысленное нарушение проверки параметров.
     *
     * Берётся только текст сообщения: путь к свойству и классы
     * ({@code org.backend.dto.…}, {@code java.…}) клиенту не нужны —
     * если другого текста нет, возвращается {@code null} и срабатывает
     * общий текст 400.
     */
    static String firstViolation(List<String> messages) {
        if (messages == null) {
            return null;
        }

        for (String message : messages) {
            if (message == null || message.isBlank()) {
                continue;
            }

            String text = message.strip();

            if (text.contains("org.backend") || text.contains("java.")) {
                continue;
            }

            return text.length() > 200 ? text.substring(0, 200) + "…" : text;
        }

        return null;
    }

    /** Текст для 413: предел берётся из исключения, иначе — из настроек. */
    String tooLargeText(long maxBytes) {
        long megabytes = maxBytes > 0
                ? Math.max(1L, Math.round(maxBytes / (1024.0 * 1024.0)))
                : Math.max(1L, maxUploadMb);

        return FILE_TOO_LARGE.formatted(megabytes);
    }

    /** Что показать клиенту, если своего текста у ошибки нет. */
    static String defaultText(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "Некорректный запрос";
            case UNAUTHORIZED -> "Требуется авторизация";
            case FORBIDDEN -> "Доступ запрещён";
            case NOT_FOUND -> NOT_FOUND;
            case CONFLICT -> "Конфликт данных";
            default -> status.is4xxClientError() ? "Запрос отклонён" : INTERNAL_ERROR;
        };
    }
}
