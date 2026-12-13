package org.backend.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Настройка TTL серверной сессии (app.auth.session-ttl-days).
 *
 * Тест без Spring и без БД: проверяется чистая функция приведения
 * значения из конфигурации. Опечатка в конфигурации не должна ни
 * ломать вход (0 или отрицательное значение), ни делать сессии
 * бессрочными (слишком большое значение).
 */
class TokenServiceTest {

    @Test
    void defaultTtlIsThirtyDays() {
        assertEquals(30, TokenService.DEFAULT_TTL_DAYS);
        assertEquals(30, TokenService.normalizeTtlDays(30));
    }

    @Test
    void positiveValueBelowUpperBoundIsKept() {
        assertEquals(1, TokenService.normalizeTtlDays(1));
        assertEquals(7, TokenService.normalizeTtlDays(7));
        assertEquals(365, TokenService.normalizeTtlDays(365));
    }

    @Test
    void zeroAndNegativeFallBackToDefault() {
        assertEquals(30, TokenService.normalizeTtlDays(0));
        assertEquals(30, TokenService.normalizeTtlDays(-1));
        assertEquals(30, TokenService.normalizeTtlDays(Long.MIN_VALUE));
    }

    @Test
    void tooLargeValueIsClampedToUpperBound() {
        assertEquals(365, TokenService.normalizeTtlDays(366));
        assertEquals(365, TokenService.normalizeTtlDays(10_000));
        assertEquals(365, TokenService.normalizeTtlDays(Long.MAX_VALUE));
    }
}
