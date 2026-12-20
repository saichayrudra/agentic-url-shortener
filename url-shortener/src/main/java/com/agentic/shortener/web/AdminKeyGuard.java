package com.agentic.shortener.web;

import com.agentic.shortener.config.ShortenerProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.stereotype.Component;

/** Protects management operations with a shared admin key, compared in constant time. */
@Component
public class AdminKeyGuard {

    public static final String HEADER = "X-Admin-Key";

    private final byte[] expected;

    public AdminKeyGuard(ShortenerProperties properties) {
        this.expected = properties.adminApiKey().getBytes(StandardCharsets.UTF_8);
    }

    public void require(String provided) {
        if (provided == null
                || !MessageDigest.isEqual(expected, provided.getBytes(StandardCharsets.UTF_8))) {
            throw new UnauthorizedException("a valid " + HEADER + " header is required");
        }
    }

    public static class UnauthorizedException extends RuntimeException {
        public UnauthorizedException(String message) {
            super(message);
        }
    }
}
