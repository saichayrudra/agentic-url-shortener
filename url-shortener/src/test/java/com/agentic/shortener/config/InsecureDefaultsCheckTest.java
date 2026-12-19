package com.agentic.shortener.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class InsecureDefaultsCheckTest {

    private static ShortenerProperties props(String adminKey, String salt) {
        return new ShortenerProperties("http://localhost:8080", 7, 5, 2048, true, adminKey,
                new ShortenerProperties.RateLimit(true, 20, 20),
                new ShortenerProperties.Clicks(100, 10, Duration.ofMillis(100), salt));
    }

    @Test
    void placeholderSecretsStopStartupOutsideDevelopmentProfiles() {
        ShortenerProperties defaults = props(InsecureDefaultsCheck.DEFAULT_ADMIN_KEY, InsecureDefaultsCheck.DEFAULT_VISITOR_SALT);
        assertThatThrownBy(() -> new InsecureDefaultsCheck(defaults, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("admin-api-key").hasMessageContaining("visitor-salt");
        assertThatThrownBy(() -> new InsecureDefaultsCheck(props("short", "a-real-salt"), new MockEnvironment()))
                .hasMessageContaining("at least 16 characters");
    }

    @Test
    void developmentProfilesAndRealSecretsStart() {
        MockEnvironment local = new MockEnvironment();
        local.setActiveProfiles("local");
        new InsecureDefaultsCheck(props(InsecureDefaultsCheck.DEFAULT_ADMIN_KEY, InsecureDefaultsCheck.DEFAULT_VISITOR_SALT), local);
        new InsecureDefaultsCheck(props("a-long-random-admin-key-1234", "a-real-salt"), new MockEnvironment());
        assertThat(InsecureDefaultsCheck.problems(props("a-long-random-admin-key-1234", "a-real-salt"))).isEmpty();
    }
}
