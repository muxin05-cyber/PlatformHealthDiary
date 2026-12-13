package org.backend.exception;

/**
 * Единый формат ошибки API: {"error": "..."}.
 * Отдаётся как JSON в UTF-8, чтобы кириллица не ломала разбор.
 */
public record ErrorResponse(String error) {
}
