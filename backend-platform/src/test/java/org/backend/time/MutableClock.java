package org.backend.time;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Часы, которые тест может двигать вперёд — для сценариев «прошло N дней».
 *
 * <h2>Зачем</h2>
 *
 * Генератор прохождений создаёт строки **только на сегодняшний день** (в зоне
 * расписания) и только на слоты, время которых уже наступило: прохождение —
 * это факт, а не план, и {@code started_at} не может быть в будущем. Поэтому
 * интеграционный тест, которому нужен «второй день» адаптивного цикла или
 * «пятый день плана таймлайна», не может позвать генератор с завтрашней датой —
 * он получит «создано 0». Вместо этого тест двигает **часы приложения**
 * ({@link org.backend.time.ScheduleTime} читает «сегодня» из бина {@link Clock})
 * и просит генератор про сегодняшний день: относительные даты в данных
 * остаются теми же, что у настоящего течения времени.
 *
 * <h2>Как пользоваться</h2>
 *
 * <pre>{@code
 * clock.plusDays(1);                 // наступил следующий день
 * LocalDate today = scheduleTime.today();
 * }</pre>
 *
 * <p>Часы живут в Spring-контексте теста ({@code @TestConfiguration} с
 * {@code @Primary}), поэтому {@code @BeforeEach} обязан вернуть их к системному
 * времени методом {@link #reset()}: иначе следующий тест в том же контексте
 * начнёт «в будущем».
 *
 * <p>Экземпляры, полученные из {@link #withZone(ZoneId)}, делят один и тот же
 * сдвиг, поэтому {@code ScheduleTime} (он зовёт {@code clock.withZone(zone)}) и
 * тест видят одно время.
 */
public final class MutableClock extends Clock {

    /** Сдвиг от системного времени; {@code null} — не двигали. */
    private final AtomicReference<Duration> shift;

    private final ZoneId zone;

    public MutableClock() {
        this(new AtomicReference<>(), ZoneOffset.UTC);
    }

    private MutableClock(AtomicReference<Duration> shift, ZoneId zone) {
        this.shift = Objects.requireNonNull(shift, "shift");
        this.zone = Objects.requireNonNull(zone, "zone");
    }

    /** Сдвинуть часы вперёд (системное время + сдвиг). */
    public void plusDays(long days) {
        shift.updateAndGet(current -> (current == null ? Duration.ZERO : current)
                .plus(Duration.ofDays(days)));
    }

    /** Сдвинуть часы на произвольный отрезок — для «через два дня и час». */
    public void plus(Duration duration) {
        shift.updateAndGet(current -> (current == null ? Duration.ZERO : current)
                .plus(duration));
    }

    /** Вернуть системное время: тест не должен оставлять контекст «в будущем». */
    public void reset() {
        shift.set(null);
    }

    /** Текущий сдвиг — для диагностики в сообщениях теста. */
    public Duration shift() {
        Duration current = shift.get();
        return current == null ? Duration.ZERO : current;
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId newZone) {
        return new MutableClock(shift, newZone);
    }

    @Override
    public Instant instant() {
        return Instant.now().plus(shift());
    }
}
