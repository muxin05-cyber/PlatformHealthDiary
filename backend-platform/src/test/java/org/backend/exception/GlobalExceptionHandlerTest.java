package org.backend.exception;

import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Что уходит клиенту при внутренней ошибке.
 *
 * Главное правило: текст исключения (SQL, имена таблиц, сообщение
 * PostgreSQL) не попадает в тело ответа — только в лог. Клиентские 4xx
 * через {@link ApiException} сохраняют свой осмысленный текст. Ветка
 * {@link ResponseStatusException} оставлена для совместимости (её может
 * бросить сам Spring) и отдаёт тот же JSON.
 *
 * Второе правило: ошибки разбора самого запроса (битый JSON,
 * отсутствующий или неверного типа параметр, неподдерживаемый метод) —
 * клиентские 400/405/415 с тем же форматом {@code {"error": …}}, а не 500
 * и не стандартное тело Spring.
 */
class GlobalExceptionHandlerTest {

    private static final String SQL =
            "select a.id, a.email from users.accounts a where a.email_hash = ?";

    /** Битое тело запроса: двойная запятая и число вместо строки. */
    private static final byte[] BROKEN_JSON =
            "{\"email\":\"x\",,,\"password\":123}".getBytes(StandardCharsets.UTF_8);

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private static String body(ResponseEntity<ErrorResponse> response) {
        return response.getBody() == null ? null : response.getBody().error();
    }

    private static void assertNoSqlLeak(String text) {
        assertFalse(text.toLowerCase().contains("select "), text);
        assertFalse(text.contains("users.accounts"), text);
        assertFalse(text.contains("не существует"), text);
    }

    @Test
    void dataAccessExceptionGivesGeneric500() {
        DataAccessException e = new BadSqlGrammarException(
                "task 1",
                SQL,
                new SQLException("ОШИБКА: отношение \"users.accounts\" не существует", "42P01")
        );

        ResponseEntity<ErrorResponse> response = handler.handleDatabase(e);

        assertEquals(500, response.getStatusCode().value());
        assertEquals(GlobalExceptionHandler.INTERNAL_ERROR, body(response));
        // Кириллица в тексте ошибки должна декодироваться одинаково у всех
        // клиентов: заголовок явно говорит charset.
        assertEquals(StandardCharsets.UTF_8, response.getHeaders().getContentType().getCharset());
        assertNoSqlLeak(body(response));
    }

    @Test
    void sqlExceptionGivesGeneric500() {
        ResponseEntity<ErrorResponse> response = handler.handleDatabase(
                new SQLException("ERROR: relation \"users.accounts\" does not exist", "42P01")
        );

        assertEquals(500, response.getStatusCode().value());
        assertEquals(GlobalExceptionHandler.INTERNAL_ERROR, body(response));
    }

    @Test
    void runtimeExceptionGivesGeneric500InsteadOfItsMessage() {
        ResponseEntity<ErrorResponse> response = handler.handleRuntime(
                new RuntimeException("JDBC exception executing SQL [" + SQL + "]")
        );

        assertEquals(500, response.getStatusCode().value());
        assertEquals(GlobalExceptionHandler.INTERNAL_ERROR, body(response));
        assertNoSqlLeak(body(response));
    }

    @Test
    void apiExceptionKeepsStatusAndClientText() {
        ResponseEntity<ErrorResponse> response = handler.handleApi(
                new ApiException(new ApiError(HttpStatus.NOT_FOUND, null, "Картинка не найдена"))
        );

        assertEquals(404, response.getStatusCode().value());
        assertEquals("Картинка не найдена", body(response));
    }

    @Test
    void apiExceptionWithoutMessageGetsHumanText() {
        ResponseEntity<ErrorResponse> unauthorized = handler.handleApi(
                ApiErrors.of(HttpStatus.UNAUTHORIZED)
        );
        ResponseEntity<ErrorResponse> notFound = handler.handleApi(
                ApiErrors.of(HttpStatus.NOT_FOUND)
        );
        ResponseEntity<ErrorResponse> conflict = handler.handleApi(
                ApiErrors.of(HttpStatus.CONFLICT)
        );

        assertEquals(401, unauthorized.getStatusCode().value());
        assertEquals("Требуется авторизация", body(unauthorized));
        assertEquals(404, notFound.getStatusCode().value());
        assertEquals("Не найдено", body(notFound));
        assertEquals(409, conflict.getStatusCode().value());
        assertEquals("Конфликт данных", body(conflict));
    }

    /** 500 с нашим текстом (чтение файла картинки) остаётся понятным, SQL там нет. */
    @Test
    void apiExceptionServerErrorKeepsOwnText() {
        ResponseEntity<ErrorResponse> response = handler.handleApi(
                ApiErrors.internal("Не удалось прочитать файл")
        );

        assertEquals(500, response.getStatusCode().value());
        assertEquals("Не удалось прочитать файл", body(response));
        assertNoSqlLeak(body(response));
    }

    /** Фабрика + обработчик: 404, текст «x» и формат {@code {"error": …}} как раньше. */
    @Test
    void notFoundFactoryKeepsStatusAndTextThroughHandler() {
        ApiException error = ApiErrors.notFound("x");

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("x", error.message());

        ResponseEntity<ErrorResponse> response = handler.handleApi(error);

        assertEquals(404, response.getStatusCode().value());
        assertEquals("x", body(response));
    }

    /** Машинный код живёт в {@link ApiError}: наружу по-прежнему уходит только текст. */
    @Test
    void apiExceptionCodeIsNotSentToClient() {
        ApiException error = new ApiException(new ApiError(
                HttpStatus.CONFLICT,
                "draft_missing",
                "Нет черновика для публикации"
        ));

        assertEquals("draft_missing", error.error().code());

        ResponseEntity<ErrorResponse> response = handler.handleApi(error);

        assertEquals(409, response.getStatusCode().value());
        assertEquals("Нет черновика для публикации", body(response));
        assertFalse(body(response).contains("draft_missing"));
    }

    /**
     * Ветка {@link ResponseStatusException} оставлена для совместимости:
     * ответ у неё тот же, что у {@link ApiException}.
     */
    @Test
    void responseStatusExceptionBranchStillAnswersSameJson() {
        ResponseEntity<ErrorResponse> response = handler.handleResponseStatus(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Картинка не найдена")
        );

        assertEquals(404, response.getStatusCode().value());
        assertEquals("Картинка не найдена", body(response));
    }

    @Test
    void missingResourceGivesNotFoundJson() {
        ResponseEntity<ErrorResponse> response = handler.handleNoResource(
                new NoResourceFoundException(HttpMethod.GET, "api/media/00000000-0000-0000-0000-000000000000")
        );

        assertEquals(404, response.getStatusCode().value());
        assertEquals("Не найдено", body(response));
    }

    /** Доменные 4xx с нашим текстом остаются как есть (пример — версия профиля). */
    @Test
    void invalidProfileVersionStillReturnsItsOwnText() {
        ResponseEntity<ErrorResponse> badVersion = handler.handleInvalidProfileVersion(
                new InvalidProfileVersionException(
                        "Заголовок If-Match не является версией профиля (epoch millis): мусор"
                )
        );

        assertEquals(400, badVersion.getStatusCode().value());
        assertTrue(body(badVersion).contains("If-Match"));
    }

    /**
     * Битый JSON: 400 с общим текстом. Разбор Jackson («JSON parse error:
     * Unexpected character …») клиенту не отдаётся — это внутренности.
     */
    @Test
    void brokenJsonGives400WithoutJacksonText() {
        HttpMessageNotReadableException e = new HttpMessageNotReadableException(
                "JSON parse error: Unexpected character (',' (code 44)): "
                        + "expected a valid value (JSON String, Number, Array, Object or token 'null', 'true' or 'false')",
                new MockHttpInputMessage(BROKEN_JSON)
        );

        ResponseEntity<ErrorResponse> response = handler.handleUnreadableBody(e);

        assertEquals(400, response.getStatusCode().value());
        assertEquals(GlobalExceptionHandler.BAD_JSON, body(response));
        assertFalse(body(response).contains("JSON parse error"));
        assertFalse(body(response).contains("Unexpected character"));
    }

    /**
     * Ловушка, из-за которой раньше был 500: исключение разбора тела —
     * тоже {@code RuntimeException}. Специальный обработчик обязан
     * побеждать общий, иначе клиент получит 500 на свою же опечатку.
     */
    @Test
    void unreadableJsonIsClientErrorThoughItIsRuntimeException() {
        HttpMessageNotReadableException e = new HttpMessageNotReadableException(
                "JSON parse error: Unexpected character",
                new MockHttpInputMessage(BROKEN_JSON)
        );

        assertTrue(e instanceof RuntimeException);

        ResponseEntity<ErrorResponse> response = handler.handleUnreadableBody(e);

        assertEquals(400, response.getStatusCode().value());
        assertEquals(GlobalExceptionHandler.BAD_JSON, body(response));
    }

    /** Отсутствующий обязательный параметр: 400 и имя — раньше тело было стандартным телом Spring. */
    @Test
    void missingRequiredParameterGives400WithName() {
        ResponseEntity<ErrorResponse> response = handler.handleMissingParameter(
                new MissingServletRequestParameterException("userId", "UUID")
        );

        assertEquals(400, response.getStatusCode().value());
        assertEquals("Не передан обязательный параметр: userId", body(response));
    }

    /** Параметр есть, но не приводится к типу (UUID): 400, а не 500. */
    @Test
    void invalidParameterFormatGives400WithName() {
        MethodArgumentTypeMismatchException e = new MethodArgumentTypeMismatchException(
                "не-uuid",
                UUID.class,
                "id",
                null,
                new IllegalArgumentException("Invalid UUID string: не-uuid")
        );

        ResponseEntity<ErrorResponse> response = handler.handleTypeMismatch(e);

        assertEquals(400, response.getStatusCode().value());
        assertEquals("Неверный формат параметра: id", body(response));
    }

    /** Неподдерживаемый метод: 405 и общий формат. */
    @Test
    void unsupportedMethodGives405() {
        ResponseEntity<ErrorResponse> response = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("PUT")
        );

        assertEquals(405, response.getStatusCode().value());
        assertEquals(GlobalExceptionHandler.METHOD_NOT_ALLOWED, body(response));
    }

    /** Не тот Content-Type тела: 415 и общий формат. */
    @Test
    void unsupportedMediaTypeGives415() {
        ResponseEntity<ErrorResponse> response = handler.handleUnsupportedMediaType(
                new HttpMediaTypeNotSupportedException(
                        MediaType.TEXT_PLAIN,
                        List.of(MediaType.APPLICATION_JSON)
                )
        );

        assertEquals(415, response.getStatusCode().value());
        assertEquals(GlobalExceptionHandler.UNSUPPORTED_MEDIA_TYPE, body(response));
    }

    /** Нарушение проверки без текста: 400 и человеческая причина по умолчанию. */
    @Test
    void constraintViolationWithoutDetailsGives400WithGenericText() {
        ResponseEntity<ErrorResponse> response = handler.handleConstraintViolation(
                new ConstraintViolationException("внутренний текст", Set.of())
        );

        assertEquals(400, response.getStatusCode().value());
        assertEquals("Некорректный запрос", body(response));
    }

    /** Первое нарушение проверки: пустые пропускаются, классы не показываются. */
    @Test
    void firstViolationPicksHumanTextAndSkipsInternalClasses() {
        assertEquals("Значение обязательно", GlobalExceptionHandler.firstViolation(List.of(
                "",
                "org.backend.dto.AnswerDto.answerValue must not be null",
                "  java.lang.IllegalArgumentException  ",
                "Значение обязательно"
        )));

        assertNull(GlobalExceptionHandler.firstViolation(List.of()));
        assertNull(GlobalExceptionHandler.firstViolation(null));
    }

    /** Слишком длинный текст нарушения обрезается, а не уходит целиком. */
    @Test
    void firstViolationTrimsLongText() {
        String violation = GlobalExceptionHandler.firstViolation(List.of("я".repeat(500)));

        assertEquals(201, violation.length());
        assertTrue(violation.endsWith("…"));
    }
}
