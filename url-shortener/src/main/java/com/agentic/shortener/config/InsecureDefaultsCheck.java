package com.agentic.shortener.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start with the built-in placeholder secrets unless the "local" or "test" profile is
 * active. The placeholders exist so the service runs out of the box on a laptop; anywhere else
 * they would mean a guessable admin key and visitor hashes anyone can reverse.
 */
@Component
public class InsecureDefaultsCheck {

    static final String DEFAULT_ADMIN_KEY = "change-me-admin-key";
    static final String DEFAULT_VISITOR_SALT = "change-me-visitor-salt";

    private static final Logger log = LoggerFactory.getLogger(InsecureDefaultsCheck.class);

    public InsecureDefaultsCheck(ShortenerProperties properties, Environment environment) {
        List<String> problems = problems(properties);
        if (problems.isEmpty()) {
            return;
        }
        boolean devProfile = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> p.equals("local") || p.equals("test"));
        if (!devProfile) {
            throw new IllegalStateException("refusing to start with placeholder secrets: " + String.join("; ", problems)
                    + ". Set them, or run with the 'local' profile for development.");
        }
        log.warn("running with placeholder secrets ({}); acceptable only for local development", problems);
    }

    static List<String> problems(ShortenerProperties properties) {
        List<String> problems = new ArrayList<>();
        String key = properties.adminApiKey();
        if (key == null || key.isBlank() || key.equals(DEFAULT_ADMIN_KEY) || key.length() < 16) {
            problems.add("shortener.admin-api-key (SHORTENER_ADMIN_KEY) must be set to at least 16 characters");
        }
        String salt = properties.clicks().visitorSalt();
        if (salt == null || salt.isBlank() || salt.equals(DEFAULT_VISITOR_SALT)) {
            problems.add("shortener.clicks.visitor-salt (SHORTENER_VISITOR_SALT) must be set");
        }
        return problems;
    }
}
