package com.agentic.shortener.link;

import java.util.Optional;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;

/**
 * Cached lookup used by the redirect path. Any write that changes what a code resolves to
 * must call {@link #evict(String)}, otherwise redirects keep serving the old answer until
 * the cache entry expires.
 */
@Component
public class LinkResolver {

    public static final String CACHE = "links";

    private final LinkRepository repository;

    public LinkResolver(LinkRepository repository) {
        this.repository = repository;
    }

    @Cacheable(cacheNames = CACHE, unless = "#result == null")
    public ResolvedLink resolve(String code) {
        Optional<Link> link = repository.findByCode(code);
        return link.map(ResolvedLink::of).orElse(null);
    }

    @CacheEvict(cacheNames = CACHE)
    public void evict(String code) {
        // annotation does the work
    }
}
