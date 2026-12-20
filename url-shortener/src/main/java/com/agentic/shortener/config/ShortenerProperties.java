package com.agentic.shortener.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * All tunables in one place so that operators (and the orchestrator's scenarios) can see
 * every reliability knob without reading code.
 */
@ConfigurationProperties(prefix = "shortener")
public record ShortenerProperties(
        @DefaultValue("http://localhost:8080") String baseUrl,
        @DefaultValue("7") int codeLength,
        @DefaultValue("5") int maxCodeAttempts,
        @DefaultValue("2048") int maxUrlLength,
        @DefaultValue("true") boolean blockPrivateHosts,
        @DefaultValue("change-me-admin-key") String adminApiKey,
        @DefaultValue RateLimit rateLimit,
        @DefaultValue Clicks clicks) {

    /** Token bucket applied per client to link creation. */
    public record RateLimit(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("20") int capacity,
            @DefaultValue("20") int refillPerMinute) {
    }

    /** Asynchronous click recording, kept off the redirect's hot path. */
    public record Clicks(
            @DefaultValue("10000") int queueCapacity,
            @DefaultValue("500") int batchSize,
            @DefaultValue("500ms") Duration flushInterval,
            @DefaultValue("change-me-visitor-salt") String visitorSalt) {
    }
}
