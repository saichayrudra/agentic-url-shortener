package com.agentic.shortener.link;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules for user-chosen aliases. Reserved words stop aliases from shadowing real routes. */
public final class AliasPolicy {

    public static final Pattern PATTERN = Pattern.compile("^[A-Za-z0-9_-]{3,32}$");

    private static final Set<String> RESERVED = Set.of(
            "api", "actuator", "admin", "health", "login", "logout", "static", "assets", "favicon.ico", "error");

    private AliasPolicy() {
    }

    /** Returns null when the alias is acceptable, otherwise the reason it is not. */
    public static String violation(String alias) {
        if (alias == null || !PATTERN.matcher(alias).matches()) {
            return "alias must be 3-32 characters of letters, digits, '_' or '-'";
        }
        if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
            return "alias '" + alias + "' is reserved";
        }
        return null;
    }
}
