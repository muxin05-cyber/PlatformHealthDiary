package org.backend.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ограничитель попыток (аудит F-06) — с управляемыми часами,
 * поэтому ожидание окна в тесте не занимает времени.
 *
 * Считаются только неуспешные попытки, поэтому ключевые проверки —
 * «release возвращает квоту» и «счётчик не уходит в минус».
 */
class RateLimitServiceTest {

    private static final Duration WINDOW = Duration.ofMinutes(5);

    @Test
    void allowsExactlyLimitAttempts() {
        MutableClock clock = new MutableClock();
        RateLimitService limiter = new RateLimitService(clock);

        for (int attempt = 1; attempt <= 10; attempt++) {
            assertTrue(limiter.tryAcquire("192.0.2.1:/api/auth/login", 10, WINDOW), "попытка " + attempt);
        }

        assertFalse(limiter.tryAcquire("192.0.2.1:/api/auth/login", 10, WINDOW), "11-я попытка");
    }

    @Test
    void windowResetAfterExpiry() {
        MutableClock clock = new MutableClock();
        RateLimitService limiter = new RateLimitService(clock);

        String key = "192.0.2.2:/api/surveys/redeem";

        for (int attempt = 1; attempt <= 20; attempt++) {
            assertTrue(limiter.tryAcquire(key, 20, WINDOW));
        }
        assertFalse(limiter.tryAcquire(key, 20, WINDOW));

        // Чуть меньше окна — счётчик ещё держится.
        clock.advance(WINDOW.minusMillis(1));
        assertFalse(limiter.tryAcquire(key, 20, WINDOW));

        // Окно истекло — счётчик начинается с нуля.
        clock.advance(Duration.ofMillis(1));
        assertTrue(limiter.tryAcquire(key, 20, WINDOW));
        assertTrue(limiter.tryAcquire(key, 20, WINDOW));
    }

    @Test
    void differentKeysAreIndependent() {
        MutableClock clock = new MutableClock();
        RateLimitService limiter = new RateLimitService(clock);

        String first = "192.0.2.3:/api/auth/login";
        String second = "192.0.2.4:/api/auth/login";
        String sameAddressOtherPath = "192.0.2.3:/api/surveys/redeem";

        for (int attempt = 1; attempt <= 10; attempt++) {
            assertTrue(limiter.tryAcquire(first, 10, WINDOW));
        }
        assertFalse(limiter.tryAcquire(first, 10, WINDOW));

        // Другой адрес — своя квота.
        assertTrue(limiter.tryAcquire(second, 10, WINDOW));
        // Тот же адрес, другой путь — тоже своя квота (ключ = адрес + путь).
        assertTrue(limiter.tryAcquire(sameAddressOtherPath, 10, WINDOW));
    }

    @Test
    void retryAfterCountsDownToWindowEnd() {
        MutableClock clock = new MutableClock();
        RateLimitService limiter = new RateLimitService(clock);

        String key = "192.0.2.5:/api/auth/register";

        assertTrue(limiter.tryAcquire(key, 1, WINDOW));
        assertEquals(300, limiter.retryAfterSeconds(key, WINDOW));

        clock.advance(Duration.ofSeconds(60));
        assertEquals(240, limiter.retryAfterSeconds(key, WINDOW));

        clock.advance(Duration.ofSeconds(239));
        assertEquals(1, limiter.retryAfterSeconds(key, WINDOW));

        clock.advance(Duration.ofSeconds(1));
        assertEquals(0, limiter.retryAfterSeconds(key, WINDOW));
        assertTrue(limiter.tryAcquire(key, 1, WINDOW));
    }

    @Test
    void unknownKeyHasNoRetryAfter() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        assertEquals(0, limiter.retryAfterSeconds("unknown:/api/auth/login", WINDOW));
    }

    @Test
    void limitZeroBlocksEverything() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        assertFalse(limiter.tryAcquire("192.0.2.6:/api/auth/login", 0, WINDOW));
    }

    /** Без окна или без ключа лимит не применяется — запросы не отбиваются. */
    @Test
    void missingKeyOrWindowIsNotLimited() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        assertTrue(limiter.tryAcquire(null, 1, WINDOW));
        assertTrue(limiter.tryAcquire("  ", 1, WINDOW));
        assertTrue(limiter.tryAcquire("key:/api/auth/login", 1, null));
        assertTrue(limiter.tryAcquire("key:/api/auth/login", 1, Duration.ZERO));
    }

    /** Разные окна для одного ключа: короткое истекает, длинное — нет. */
    @Test
    void longerWindowKeepsCounter() {
        MutableClock clock = new MutableClock();
        RateLimitService limiter = new RateLimitService(clock);

        String key = "192.0.2.7:/api/auth/login";

        assertTrue(limiter.tryAcquire(key, 10, WINDOW));
        clock.advance(Duration.ofMinutes(4));

        // Тот же ключ в окне 5 минут: счётчик ещё жив, попытки считаются дальше.
        for (int attempt = 2; attempt <= 10; attempt++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW));
        }
        assertFalse(limiter.tryAcquire(key, 10, WINDOW));
    }

    @Test
    void tracksKeysItCounts() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        assertTrue(limiter.tryAcquire("a:/api/auth/login", 1, WINDOW));
        assertTrue(limiter.tryAcquire("b:/api/auth/login", 1, WINDOW));
        assertEquals(2, limiter.trackedKeys());
    }

    /**
     * Главное правило: успешные запросы квоту не тратят. Десять успешных
     * входов подряд не мешают следующим десяти неуспешным — 429 только
     * на одиннадцатой неудаче.
     */
    @Test
    void releasedAttemptsDoNotConsumeQuota() {
        MutableClock clock = new MutableClock();
        RateLimitService limiter = new RateLimitService(clock);

        String key = "192.0.2.8:/api/auth/login";

        for (int success = 1; success <= 10; success++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW), "успешный вход " + success);
            limiter.release(key);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW), "неудача " + failure);
        }

        assertFalse(limiter.tryAcquire(key, 10, WINDOW), "11-я неудача");
    }

    /** Неуспешные попытки без release копятся: 11-я не проходит. */
    @Test
    void unreleasedAttemptsBlockEleventhOne() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        String key = "192.0.2.9:/api/auth/login";

        for (int failure = 1; failure <= 10; failure++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW), "неудача " + failure);
        }

        assertFalse(limiter.tryAcquire(key, 10, WINDOW));
    }

    /**
     * Лишние release не уводят счётчик в минус: иначе лимит разрешил бы
     * больше попыток, чем настроено.
     */
    @Test
    void releaseDoesNotGoBelowZero() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        String key = "192.0.2.10:/api/auth/login";

        // Ключа ещё нет — release не создаёт счётчик и ничего не ломает.
        limiter.release(key);
        assertEquals(0, limiter.trackedKeys());

        for (int extra = 1; extra <= 50; extra++) {
            limiter.release(key);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW), "неудача " + failure);
        }

        assertFalse(limiter.tryAcquire(key, 10, WINDOW), "11-я неудача");
    }

    /** Одна попытка, десять release: квота по-прежнему полная, но не больше. */
    @Test
    void repeatedReleaseOfSingleAttemptIsIdempotent() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        String key = "192.0.2.11:/api/auth/login";

        assertTrue(limiter.tryAcquire(key, 10, WINDOW));
        limiter.release(key);

        for (int extra = 1; extra <= 9; extra++) {
            limiter.release(key);
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW), "неудача " + failure);
        }

        assertFalse(limiter.tryAcquire(key, 10, WINDOW), "11-я неудача");
    }

    /** Окно истекло до release — снимать нечего, новое окно полноценное. */
    @Test
    void releaseAfterWindowExpiryIsNoop() {
        MutableClock clock = new MutableClock();
        RateLimitService limiter = new RateLimitService(clock);

        String key = "192.0.2.12:/api/auth/login";

        assertTrue(limiter.tryAcquire(key, 10, WINDOW));
        clock.advance(WINDOW);

        limiter.release(key);

        for (int failure = 1; failure <= 10; failure++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW), "неудача " + failure);
        }

        assertFalse(limiter.tryAcquire(key, 10, WINDOW), "11-я неудача");
    }

    /** null и пустой ключ для release — молчаливый no-op. */
    @Test
    void releaseOfBlankKeyIsNoop() {
        RateLimitService limiter = new RateLimitService(new MutableClock());

        limiter.release(null);
        limiter.release("");
        limiter.release("   ");

        assertEquals(0, limiter.trackedKeys());
    }

    /**
     * Параллельные acquire+release не оставляют «хвоста» и не уводят
     * счётчик в минус: после 400 успешных запросов квота всё ещё равна 10
     * неуспешным попыткам.
     */
    @Test
    void concurrentAcquireAndReleaseKeepsCounterAtZero() throws Exception {
        RateLimitService limiter = new RateLimitService(new MutableClock());
        String key = "192.0.2.13:/api/auth/login";

        int threads = 8;
        int perThread = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();

        try {
            for (int thread = 0; thread < threads; thread++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int request = 0; request < perThread; request++) {
                        assertTrue(limiter.tryAcquire(key, 1000, WINDOW));
                        limiter.release(key);
                    }
                    return null;
                }));
            }

            start.countDown();

            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        for (int failure = 1; failure <= 10; failure++) {
            assertTrue(limiter.tryAcquire(key, 10, WINDOW), "неудача " + failure);
        }

        assertFalse(limiter.tryAcquire(key, 10, WINDOW), "11-я неудача");
    }

    /** Часы, которые тест двигает вручную. */
    private static final class MutableClock extends Clock {

        private Instant instant = Instant.parse("2026-10-24T12:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }

        @Override
        public long millis() {
            return instant.toEpochMilli();
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }
}
