package com.agentic.shortener.redirect;

import com.agentic.shortener.link.LinkService;
import com.agentic.shortener.link.ResolvedLink;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves short links. 302 (not 301) plus {@code Cache-Control: no-store} keeps browsers from
 * caching the redirect, so every click reaches the server and expiry or deactivation takes
 * effect at once.
 */
@RestController
public class RedirectController {

    private final LinkService linkService;

    public RedirectController(LinkService linkService) {
        this.linkService = linkService;
    }

    @GetMapping("/{code:[A-Za-z0-9_-]{3,32}}")
    public ResponseEntity<Void> redirect(@PathVariable String code) {
        ResolvedLink link = linkService.resolveForRedirect(code);
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, URI.create(link.targetUrl()).toString())
                .cacheControl(CacheControl.noStore())
                .build();
    }
}
