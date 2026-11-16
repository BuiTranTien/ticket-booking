package com.ticketbooking.shared.time;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The application's only time source. Every deadline, Sales Cutoff and "Show has taken place"
 * judgement reads this {@link Clock}; never call {@code Instant.now()} or similar directly.
 * Tests replace it with a controllable Clock.
 */
@Configuration(proxyBeanMethods = false)
public class ClockConfiguration {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
