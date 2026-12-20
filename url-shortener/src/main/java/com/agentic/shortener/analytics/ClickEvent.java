package com.agentic.shortener.analytics;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "click_events")
public class ClickEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "link_id", nullable = false)
    private long linkId;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "click_day", nullable = false)
    private LocalDate day;

    @Column(name = "referrer_host")
    private String referrerHost;

    @Column(name = "visitor_hash", nullable = false, length = 16)
    private String visitorHash;

    @Column(nullable = false, length = 16)
    private String device;

    @Column(nullable = false, length = 16)
    private String browser;

    @Column(nullable = false)
    private boolean bot;

    protected ClickEvent() {
        // for JPA
    }

    public ClickEvent(long linkId, Instant occurredAt, LocalDate day, String referrerHost, String visitorHash,
            String device, String browser, boolean bot) {
        this.linkId = linkId;
        this.occurredAt = occurredAt;
        this.day = day;
        this.referrerHost = referrerHost;
        this.visitorHash = visitorHash;
        this.device = device;
        this.browser = browser;
        this.bot = bot;
    }

    public long getLinkId() {
        return linkId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public LocalDate getDay() {
        return day;
    }

    public String getReferrerHost() {
        return referrerHost;
    }

    public String getVisitorHash() {
        return visitorHash;
    }

    public String getDevice() {
        return device;
    }

    public String getBrowser() {
        return browser;
    }

    public boolean isBot() {
        return bot;
    }
}
