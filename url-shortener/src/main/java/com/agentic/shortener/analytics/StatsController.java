package com.agentic.shortener.analytics;

import com.agentic.shortener.web.AdminKeyGuard;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class StatsController {

    private final AnalyticsService analytics;
    private final AdminKeyGuard adminKeyGuard;

    public StatsController(AnalyticsService analytics, AdminKeyGuard adminKeyGuard) {
        this.analytics = analytics;
        this.adminKeyGuard = adminKeyGuard;
    }

    /** Usage stats are owner data, so they need the admin key like other management calls. */
    @GetMapping("/api/v1/links/{code}/stats")
    public LinkStats stats(@PathVariable String code, @RequestParam(defaultValue = "30") int days,
            @RequestHeader(name = AdminKeyGuard.HEADER, required = false) String adminKey) {
        adminKeyGuard.require(adminKey);
        return analytics.stats(code, days);
    }
}
