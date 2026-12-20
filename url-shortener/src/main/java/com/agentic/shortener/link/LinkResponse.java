package com.agentic.shortener.link;

import java.time.Instant;

public record LinkResponse(
        String code,
        String shortUrl,
        String url,
        boolean customAlias,
        Instant createdAt,
        Instant expiresAt,
        String status) {

    static LinkResponse from(Link link, String baseUrl, Instant now) {
        String status = !link.isActive() ? "DEACTIVATED" : link.isExpiredAt(now) ? "EXPIRED" : "ACTIVE";
        return new LinkResponse(link.getCode(), baseUrl + "/" + link.getCode(), link.getTargetUrl(),
                link.isCustomAlias(), link.getCreatedAt(), link.getExpiresAt(), status);
    }
}
