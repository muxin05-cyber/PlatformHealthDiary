package org.backend.security;

import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * In-memory ограничитель попыток (счётчик в скользящем окне) — аудит F-06.
 *
 * Хранилище — ConcurrentHashMap в памяти процесса: без Redis и без таблиц
 * БД, потому что лимит защищает от перебора пароля и кодов доступа, а не
 * является источником правды. Минус решения осознанный: при нескольких
 * экземплярах backend'а счётчики у каждого свои (перебор можно распараллелить
 * по инстансам), после перезапуска окна сбрасываются. Для одного сервера
 * и учебного проекта этого достаточно; переход на общий стор —
 * отдельная задача.
 *
 * Окно фиксированное: первый запрос по ключу открывает окно, все
 * запросы внутри окна считаются, по его истечении счётчик начинается
 * с нуля. Классический sliding window дороже, а разница для лимита
 * «10 попыток за 5 минут» несущественна.
 *
 * <b>По умолчанию считаются только неуспешные попытки.</b> Лимит защищает
 * от перебора пароля и кодов доступа, а перебор идёт <i>неудачными</i>
 * запросами.
 * Поэтому {@link #tryAcquire} резервирует попытку до обработки запроса
 * (иначе параллельный перебор проскочил бы мимо лимита), а
 * {@link #release} возвращает её, если запрос оказался успешным
 * (2xx/3xx) или завершился серверным сбоем (5xx). Резерв «до» нужен, потому что
 * статус ответа известен только после обработки, а решение «пускать или
 * нет» принимается до неё; возврат «после» делает счётчик числом
 * неуспешных попыток. Побочный эффект: пока запрос в работе, он занимает
 * одну попытку, поэтому 11 одновременных успешных входов с одного адреса
 * всё равно дадут одному из них 429 — на практике это секунды.
 *
 * Если попытка ценна сама по себе (регистрация, платный запрос к LLM),
 * вызывающий не возвращает резерв успехом — просто не зовёт
 * {@link #release}. Сервису для этого ничего менять не нужно.
 *
 * Потокобезопасность: ключ -> счётчик через computeIfAbsent, инкремент
 * и декремент под synchronized на самом счётчике. Держится один счётчик
 * на ключ, а не вся карта. Счётчик, ушедший в минус, разрешил бы больше
 * {@code limit} попыток, поэтому {@link #release} не опускается ниже нуля.
 */
@Service
public class RateLimitService {

    /**
     * Потолок числа ключей. Ключ содержит адрес клиента, поэтому перебор
     * с большого числа адресов иначе копил бы записи бесконечно. При
     * превышении сначала выкидываются истёкшие окна, а если их нет —
     * карта очищается целиком: все окна короткие (минуты), так что
     * худшее следствие — сброс счётчиков, а не отказ в работе.
     */
    private static final int MAX_KEYS = 10_000;

    private final Clock clock;
    private final ConcurrentMap<String, Counter> counters = new ConcurrentHashMap<>();

    public RateLimitService(Clock clock) {
        this.clock = clock;
    }

    /**
     * Зарезервировать попытку.
     *
     * Внутри окна разрешено не больше {@code limit} попыток; каждая
     * попытка считается, в том числе последняя разрешённая. После
     * истечения окна счётчик обнуляется первым же запросом.
     *
     * Зарезервированную попытку нужно вернуть через {@link #release},
     * если запрос оказался успешным или завершился серверным сбоем: иначе
     * успешные входы тратили бы квоту (см. javadoc класса).
     *
     * @param key    ключ лимита (IP + путь; см. RateLimitFilter)
     * @param limit  число попыток в окне; {@code <= 0} — лимит отключён
     * @param window длина окна; null/ноль/отрицательное — лимит отключён
     * @return true — попытка разрешена, false — превышен лимит
     */
    public boolean tryAcquire(String key, int limit, Duration window) {
        if (key == null || key.isBlank() || window == null || window.isZero() || window.isNegative()) {
            // Нет ключа или окна — считать нечего: лучше пропустить запрос,
            // чем падать на 500 из-за опечатки в конфигурации.
            return true;
        }

        if (limit <= 0) {
            return false;
        }

        purgeIfOversized();

        long windowMillis = window.toMillis();
        long now = clock.millis();

        Counter counter = counters.computeIfAbsent(key, ignored -> new Counter());

        synchronized (counter) {
            if (counter.windowStartMillis == Counter.NOT_STARTED
                    || now - counter.windowStartMillis >= counter.windowMillis) {
                counter.windowStartMillis = now;
                counter.windowMillis = windowMillis;
                counter.count = 0;
            }

            counter.count++;

            return counter.count <= limit;
        }
    }

    /**
     * Вернуть зарезервированную попытку: запрос не был неудачной попыткой
     * (успех 2xx/3xx, серверный сбой 5xx, исключение из цепочки).
     *
     * Счётчик не опускается ниже нуля и не трогается, если окно уже
     * истекло: следующий {@link #tryAcquire} всё равно начнёт окно заново,
     * а «минус» разрешил бы лишние попытки. Неизвестный ключ и ключ без
     * отсчёта — no-op, поэтому release можно звать без парных проверок.
     *
     * @param key ключ лимита; null/пустой — no-op
     */
    public void release(String key) {
        if (key == null || key.isBlank()) {
            return;
        }

        Counter counter = counters.get(key);

        if (counter == null) {
            return;
        }

        synchronized (counter) {
            if (counter.windowStartMillis == Counter.NOT_STARTED) {
                return;
            }

            if (clock.millis() - counter.windowStartMillis >= counter.windowMillis) {
                return;
            }

            if (counter.count > 0) {
                counter.count--;
            }
        }
    }

    /**
     * Сколько секунд осталось до конца текущего окна ключа.
     * Используется для заголовка Retry-After; 0 — окна нет или оно истекло.
     *
     * Секунды округляются вверх: «подождите 0 секунд» — бессмысленный
     * ответ, поэтому минимум 1.
     */
    public long retryAfterSeconds(String key, Duration window) {
        if (key == null || window == null || window.isZero() || window.isNegative()) {
            return 0;
        }

        Counter counter = counters.get(key);

        if (counter == null) {
            return 0;
        }

        synchronized (counter) {
            if (counter.windowStartMillis == Counter.NOT_STARTED) {
                return 0;
            }

            long remaining = counter.windowMillis - (clock.millis() - counter.windowStartMillis);

            if (remaining <= 0) {
                return 0;
            }

            return Math.max(1, (remaining + 999) / 1000);
        }
    }

    /** Текущее число отслеживаемых ключей (наблюдаемость и тесты). */
    public int trackedKeys() {
        return counters.size();
    }

    private void purgeIfOversized() {
        if (counters.size() <= MAX_KEYS) {
            return;
        }

        long now = clock.millis();
        Iterator<Map.Entry<String, Counter>> iterator = counters.entrySet().iterator();

        while (iterator.hasNext()) {
            Counter counter = iterator.next().getValue();

            synchronized (counter) {
                if (counter.windowStartMillis != Counter.NOT_STARTED
                        && now - counter.windowStartMillis >= counter.windowMillis) {
                    iterator.remove();
                }
            }
        }

        if (counters.size() > MAX_KEYS) {
            counters.clear();
        }
    }

    /** Счётчик одного ключа: начало окна, длина окна, число попыток. */
    private static final class Counter {

        private static final long NOT_STARTED = Long.MIN_VALUE;

        private long windowStartMillis = NOT_STARTED;
        private long windowMillis;
        private int count;
    }
}
