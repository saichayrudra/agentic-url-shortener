package com.agentic.shortener.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentic.shortener.config.ShortenerProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class UrlValidatorTest {

    private final UrlValidator validator = new UrlValidator(new ShortenerProperties(
            "http://localhost:8080", 7, 5, 2048, true, "k",
            new ShortenerProperties.RateLimit(true, 10, 10),
            new ShortenerProperties.Clicks(100, 10, java.time.Duration.ofMillis(100), "s")));

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com", "http://example.com/a?b=c#d", "https://sub.example.co.uk:8443/x"})
    void acceptsPublicHttpUrls(String url) {
        assertThat(validator.validate(url)).isEqualTo(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://example.com", "javascript:alert(1)", "file:///etc/passwd", "example.com", "", "   "})
    void rejectsNonHttpOrMalformed(String url) {
        assertThatThrownBy(() -> validator.validate(url)).isInstanceOf(InvalidUrlException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://localhost/admin", "http://127.0.0.1:8080", "http://10.0.0.5", "http://192.168.1.1",
        "http://172.16.0.1", "http://169.254.169.254/latest/meta-data", "http://[::1]/", "http://[fd00::1]/",
        "http://0.0.0.0", "http://2130706433", "http://0x7f000001", "http://printer.local", "http://100.64.0.1",
        "http://metadata.google.internal"})
    void rejectsInternalHosts(String url) {
        assertThatThrownBy(() -> validator.validate(url))
                .isInstanceOf(InvalidUrlException.class)
                .hasMessageContaining("internal");
    }

    @org.junit.jupiter.api.Test
    void rejectsEmbeddedCredentials() {
        assertThatThrownBy(() -> validator.validate("https://user:pass@example.com"))
                .isInstanceOf(InvalidUrlException.class)
                .hasMessageContaining("credentials");
    }

    @org.junit.jupiter.api.Test
    void rejectsOverlongUrls() {
        String url = "https://example.com/" + "a".repeat(2100);
        assertThatThrownBy(() -> validator.validate(url)).isInstanceOf(InvalidUrlException.class);
    }
}
