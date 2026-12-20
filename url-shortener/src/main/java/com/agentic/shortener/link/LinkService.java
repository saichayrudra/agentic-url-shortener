package com.agentic.shortener.link;

import com.agentic.shortener.config.ShortenerProperties;
import java.time.Clock;
import java.time.Instant;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LinkService {

    private final LinkRepository repository;
    private final LinkResolver resolver;
    private final CodeGenerator codeGenerator;
    private final UrlValidator urlValidator;
    private final ShortenerProperties properties;
    private final Clock clock;

    public LinkService(LinkRepository repository, LinkResolver resolver, CodeGenerator codeGenerator,
            UrlValidator urlValidator, ShortenerProperties properties, Clock clock) {
        this.repository = repository;
        this.resolver = resolver;
        this.codeGenerator = codeGenerator;
        this.urlValidator = urlValidator;
        this.properties = properties;
        this.clock = clock;
    }

    public LinkResponse create(CreateLinkRequest request) {
        String url = urlValidator.validate(request.url());
        Instant now = clock.instant();
        if (request.expiresAt() != null && !request.expiresAt().isAfter(now)) {
            throw new IllegalArgumentException("expiresAt must be in the future");
        }
        if (request.alias() != null && !request.alias().isBlank()) {
            return toResponse(createWithAlias(url, request.alias().strip(), now, request.expiresAt()), now);
        }
        return toResponse(createWithGeneratedCode(url, now, request.expiresAt()), now);
    }

    private Link createWithAlias(String url, String alias, Instant now, Instant expiresAt) {
        String violation = AliasPolicy.violation(alias);
        if (violation != null) {
            throw new IllegalArgumentException(violation);
        }
        if (repository.existsByCode(alias)) {
            throw new AliasConflictException(alias);
        }
        try {
            // The unique constraint is the real guard; the check above only gives a fast answer.
            return repository.saveAndFlush(new Link(alias, url, true, now, expiresAt));
        } catch (DataIntegrityViolationException e) {
            throw new AliasConflictException(alias);
        }
    }

    private Link createWithGeneratedCode(String url, Instant now, Instant expiresAt) {
        for (int attempt = 1; attempt <= properties.maxCodeAttempts(); attempt++) {
            String code = codeGenerator.generate(properties.codeLength());
            if (repository.existsByCode(code)) {
                continue;
            }
            try {
                return repository.saveAndFlush(new Link(code, url, false, now, expiresAt));
            } catch (DataIntegrityViolationException e) {
                // lost a race for the same code; try another
            }
        }
        throw new IllegalStateException("could not allocate a unique code after "
                + properties.maxCodeAttempts() + " attempts");
    }

    public LinkResponse get(String code) {
        Link link = repository.findByCode(code).orElseThrow(() -> new LinkNotFoundException(code));
        return toResponse(link, clock.instant());
    }

    /** Resolves a code for redirecting; throws when it is unknown, expired or deactivated. */
    public ResolvedLink resolveForRedirect(String code) {
        ResolvedLink link = resolver.resolve(code);
        if (link == null) {
            throw new LinkNotFoundException(code);
        }
        if (!link.active()) {
            throw new LinkGoneException(code, "deactivated");
        }
        if (link.expiresAt() != null && !clock.instant().isBefore(link.expiresAt())) {
            throw new LinkGoneException(code, "expired");
        }
        return link;
    }

    @Transactional
    public void deactivate(String code) {
        Link link = repository.findByCode(code).orElseThrow(() -> new LinkNotFoundException(code));
        link.deactivate(clock.instant());
        repository.save(link);
        resolver.evict(code);
    }

    private LinkResponse toResponse(Link link, Instant now) {
        return LinkResponse.from(link, properties.baseUrl(), now);
    }
}
