package com.agentic.shortener.analytics;

import java.net.URI;
import java.util.Locale;

/** Coarse, dependency-free user-agent and referrer classification for analytics. */
public final class ClickClassifier {

    private static final String[] BOT_MARKERS = {
        "bot", "crawler", "spider", "slurp", "curl/", "wget/", "python-requests", "httpclient", "headless",
        "facebookexternalhit", "preview"
    };

    private ClickClassifier() {
    }

    public static boolean isBot(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return true;
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        for (String marker : BOT_MARKERS) {
            if (ua.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    public static String device(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "unknown";
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        if (ua.contains("ipad") || ua.contains("tablet")) {
            return "tablet";
        }
        if (ua.contains("mobi") || ua.contains("iphone") || ua.contains("android")) {
            return "mobile";
        }
        return "desktop";
    }

    public static String browser(String userAgent) {
        if (userAgent == null) {
            return "other";
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        // Order matters: Edge and Opera also claim Chrome, Chrome also claims Safari.
        if (ua.contains("edg/")) {
            return "edge";
        }
        if (ua.contains("opr/") || ua.contains("opera")) {
            return "opera";
        }
        if (ua.contains("firefox/")) {
            return "firefox";
        }
        if (ua.contains("chrome/") || ua.contains("crios/")) {
            return "chrome";
        }
        if (ua.contains("safari/")) {
            return "safari";
        }
        return "other";
    }

    /** Host part of the Referer header, lower-cased; null for direct traffic or junk. */
    public static String referrerHost(String referer) {
        if (referer == null || referer.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(referer.strip()).getHost();
            if (host == null) {
                return null;
            }
            host = host.toLowerCase(Locale.ROOT);
            return host.length() > 255 ? host.substring(0, 255) : host;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
