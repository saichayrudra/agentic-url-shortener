package com.agentic.shortener.link;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/**
 * Random base62 codes. Random (not sequential) codes cannot be enumerated, and 62^7 (about
 * 3.5e12) values make collisions rare; the service still retries on collision.
 */
@Component
public class CodeGenerator {

    static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private final SecureRandom random = new SecureRandom();

    public String generate(int length) {
        if (length < 4) {
            throw new IllegalArgumentException("code length must be at least 4");
        }
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }
}
