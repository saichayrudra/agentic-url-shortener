package com.agentic.shortener.analytics;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Usage statistics for one link over a window of days. All counts exclude bot traffic,
 * which is reported separately as {@code botClicks}.
 */
public record LinkStats(
        String code,
        int windowDays,
        long totalClicksAllTime,
        long clicks,
        long uniqueVisitors,
        long botClicks,
        Instant lastClickAt,
        List<DayCount> clicksByDay,
        List<Bucket> topReferrers,
        List<Bucket> devices,
        List<Bucket> browsers) {

    public record DayCount(LocalDate day, long clicks, long uniqueVisitors) {
    }

    public record Bucket(String key, long clicks) {
    }
}
