package com.agentic.shortener.analytics;

import com.agentic.shortener.config.ShortenerProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Records clicks without slowing the redirect: the request thread only classifies the click
 * and offers it to a bounded queue; a scheduled task writes batches. When the queue is full
 * the click is dropped and counted ({@code shortener.clicks.dropped}) rather than blocking
 * redirects. Trade-off: up to one flush interval of clicks can be lost on a hard crash.
 */
@Component
public class ClickRecorder {

    private static final Logger log = LoggerFactory.getLogger(ClickRecorder.class);

    private final BlockingQueue<ClickEvent> queue;
    private final ClickEventRepository repository;
    private final ShortenerProperties.Clicks config;
    private final Clock clock;
    private final Counter recorded;
    private final Counter dropped;
    private final Counter bots;

    public ClickRecorder(ClickEventRepository repository, ShortenerProperties properties, Clock clock,
            MeterRegistry meters) {
        this.repository = repository;
        this.config = properties.clicks();
        this.clock = clock;
        this.queue = new ArrayBlockingQueue<>(config.queueCapacity());
        this.recorded = meters.counter("shortener.clicks.recorded");
        this.dropped = meters.counter("shortener.clicks.dropped");
        this.bots = meters.counter("shortener.clicks.bots");
        meters.gauge("shortener.clicks.queue.depth", queue, BlockingQueue::size);
    }

    public void record(long linkId, String clientIp, String userAgent, String referer) {
        Instant now = clock.instant();
        boolean bot = ClickClassifier.isBot(userAgent);
        if (bot) {
            bots.increment();
        }
        ClickEvent event = new ClickEvent(linkId, now, now.atZone(ZoneOffset.UTC).toLocalDate(),
                ClickClassifier.referrerHost(referer), visitorHash(clientIp, userAgent),
                ClickClassifier.device(userAgent), ClickClassifier.browser(userAgent), bot);
        if (!queue.offer(event)) {
            dropped.increment();
        }
    }

    /** Writes everything queued so far. Called on a schedule, on shutdown, and by tests. */
    @Scheduled(fixedDelayString = "${shortener.clicks.flush-interval:500ms}")
    public synchronized int flush() {
        int written = 0;
        List<ClickEvent> batch = new ArrayList<>(config.batchSize());
        while (queue.drainTo(batch, config.batchSize()) > 0) {
            try {
                repository.saveAll(batch);
                written += batch.size();
                recorded.increment(batch.size());
            } catch (RuntimeException e) {
                dropped.increment(batch.size());
                log.warn("dropped {} clicks after a write failure", batch.size(), e);
            }
            batch.clear();
        }
        return written;
    }

    @PreDestroy
    void flushOnShutdown() {
        flush();
    }

    private String visitorHash(String clientIp, String userAgent) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String material = config.visitorSalt() + '|' + clientIp + '|' + (userAgent == null ? "" : userAgent);
            byte[] hash = digest.digest(material.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
