package com.agentic.shortener.web;

import com.agentic.shortener.config.ShortenerProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Applies the create-link rate limit per client IP and answers 429 with Retry-After. */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter limiter;
    private final boolean enabled;
    private final Counter rejected;

    public RateLimitFilter(ShortenerProperties properties, Clock clock, MeterRegistry meters) {
        ShortenerProperties.RateLimit config = properties.rateLimit();
        this.enabled = config.enabled();
        this.limiter = new RateLimiter(config.capacity(), config.refillPerMinute(), clock);
        this.rejected = meters.counter("shortener.ratelimit.rejected");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !enabled || !"POST".equals(request.getMethod()) || !"/api/v1/links".equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Uses the socket address. Honouring X-Forwarded-For needs a trusted-proxy list,
        // otherwise any client could pick its own bucket.
        long retryAfter = limiter.tryAcquire(request.getRemoteAddr());
        if (retryAfter == 0) {
            chain.doFilter(request, response);
            return;
        }
        rejected.increment();
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Too Many Requests\",\"status\":429,"
                + "\"detail\":\"rate limit exceeded, retry after " + retryAfter + " seconds\","
                + "\"code\":\"rate_limited\"}");
    }
}
