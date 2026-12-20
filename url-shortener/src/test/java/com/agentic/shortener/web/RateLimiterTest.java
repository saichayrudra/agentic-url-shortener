package com.agentic.shortener.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentic.shortener.support.MutableClock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));

    @Test
    void allowsBurstUpToCapacityThenAsksToWait() {
        RateLimiter limiter = new RateLimiter(3, 60, clock);
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isEqualTo(1); // 60/min refills one token per second
    }

    @Test
    void refillsOverTime() {
        RateLimiter limiter = new RateLimiter(1, 6, clock); // one token per 10 seconds
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isEqualTo(10);
        clock.advance(Duration.ofSeconds(10));
        assertThat(limiter.tryAcquire("a")).isZero();
    }

    @Test
    void keysAreIndependent() {
        RateLimiter limiter = new RateLimiter(1, 1, clock);
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("b")).isZero();
        assertThat(limiter.tryAcquire("a")).isPositive();
        assertThat(limiter.trackedKeys()).isEqualTo(2);
    }

    @Test
    void neverExceedsCapacityAfterLongIdle() {
        RateLimiter limiter = new RateLimiter(2, 60, clock);
        clock.advance(Duration.ofHours(5));
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isPositive();
    }

    @Test
    void rejectsInvalidConfiguration() {
        assertThatThrownBy(() -> new RateLimiter(0, 1, clock)).isInstanceOf(IllegalArgumentException.class);
    }
}
