package org.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Часы приложения как бин — чтобы у RateLimitService были управляемые
 * часы и в тестах (fixed/mutable Clock), и в рантайме (системные UTC).
 *
 * Время окон лимитов считается по {@link Clock#millis()}, поэтому
 * тест двигает окно без Thread.sleep.
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
