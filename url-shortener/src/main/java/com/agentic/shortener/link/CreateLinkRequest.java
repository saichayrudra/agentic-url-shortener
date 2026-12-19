package com.agentic.shortener.link;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;

/**
 * @param url destination, http or https only
 * @param alias optional custom code
 * @param expiresAt optional absolute expiry; must be in the future
 */
public record CreateLinkRequest(@NotBlank String url, String alias, Instant expiresAt) {
}
