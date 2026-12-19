package com.agentic.shortener.analytics;

import com.agentic.shortener.link.Link;
import com.agentic.shortener.link.LinkNotFoundException;
import com.agentic.shortener.link.LinkRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AnalyticsService {

    public static final int MAX_WINDOW_DAYS = 90;

    private final LinkRepository links;
    private final ClickEventRepository clicks;
    private final Clock clock;

    public AnalyticsService(LinkRepository links, ClickEventRepository clicks, Clock clock) {
        this.links = links;
        this.clicks = clicks;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public LinkStats stats(String code, int days) {
        if (days < 1 || days > MAX_WINDOW_DAYS) {
            throw new IllegalArgumentException("days must be between 1 and " + MAX_WINDOW_DAYS);
        }
        Link link = links.findByCode(code).orElseThrow(() -> new LinkNotFoundException(code));
        long id = link.getId();
        LocalDate today = clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate from = today.minusDays(days - 1L);

        List<LinkStats.DayCount> byDay = new ArrayList<>();
        for (Object[] row : clicks.clicksByDay(id, from)) {
            byDay.add(new LinkStats.DayCount((LocalDate) row[0], (Long) row[1], (Long) row[2]));
        }
        return new LinkStats(
                code,
                days,
                clicks.countAllTimeClicks(id),
                clicks.countClicks(id, from, false),
                clicks.countUniqueVisitors(id, from),
                clicks.countClicks(id, from, true),
                clicks.lastClickAt(id),
                byDay,
                buckets(clicks.topReferrers(id, from, PageRequest.of(0, 10))),
                buckets(clicks.byDevice(id, from)),
                buckets(clicks.byBrowser(id, from)));
    }

    private static List<LinkStats.Bucket> buckets(List<Object[]> rows) {
        return rows.stream().map(r -> new LinkStats.Bucket((String) r[0], (Long) r[1])).toList();
    }
}
