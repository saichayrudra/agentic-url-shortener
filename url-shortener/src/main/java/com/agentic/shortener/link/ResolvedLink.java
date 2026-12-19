package com.agentic.shortener.link;

import java.time.Instant;

/** The small, cacheable projection the redirect path needs. */
public record ResolvedLink(long id, String code, String targetUrl, Instant expiresAt, boolean active) {

    static ResolvedLink of(Link link) {
        return new ResolvedLink(link.getId(), link.getCode(), link.getTargetUrl(), link.getExpiresAt(), link.isActive());
    }
}
