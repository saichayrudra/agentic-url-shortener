package com.agentic.shortener.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    /** Injected everywhere time matters so tests can control expiry deterministically. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
