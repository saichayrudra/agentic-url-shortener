package com.agentic.shortener.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agentic.shortener.support.MutableClock;
import com.agentic.shortener.support.TestClockConfig;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestClockConfig.class)
class AnalyticsIntegrationTest {

    static final String ADMIN = "test-admin-key";

    @Autowired
    MockMvc mvc;

    @Autowired
    ClickRecorder recorder;

    @Autowired
    MutableClock clock;

    private String createLink(String alias) throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/promo\",\"alias\":\"" + alias + "\"}"))
                .andExpect(status().isCreated());
        return alias;
    }

    private void click(String code, String ip, String ua, String referer) throws Exception {
        mvc.perform(get("/" + code)
                        .header("User-Agent", ua)
                        .header("Referer", referer == null ? "" : referer)
                        .with(r -> {
                            r.setRemoteAddr(ip);
                            return r;
                        }))
                .andExpect(status().isFound());
    }

    @Test
    void aggregatesClicksVisitorsReferrersDevicesAndExcludesBots() throws Exception {
        String code = createLink("stats-demo");
        click(code, "198.51.100.1", ClickClassifierTest.CHROME_DESKTOP, "https://news.example.com/a");
        click(code, "198.51.100.1", ClickClassifierTest.CHROME_DESKTOP, "https://news.example.com/b");
        click(code, "198.51.100.2", ClickClassifierTest.SAFARI_IPHONE, "https://social.example.org/");
        click(code, "198.51.100.3", ClickClassifierTest.SAFARI_IPHONE, null);
        click(code, "198.51.100.4", "Googlebot/2.1", null);
        mvc.perform(head("/" + code)).andExpect(status().isFound()); // not a click

        clock.advance(Duration.ofDays(1));
        click(code, "198.51.100.1", ClickClassifierTest.CHROME_DESKTOP, "https://news.example.com/c");

        assertThat(recorder.flush()).isEqualTo(6);

        mvc.perform(get("/api/v1/links/" + code + "/stats?days=7").header("X-Admin-Key", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clicks").value(5))
                .andExpect(jsonPath("$.totalClicksAllTime").value(5))
                .andExpect(jsonPath("$.uniqueVisitors").value(3))
                .andExpect(jsonPath("$.botClicks").value(1))
                .andExpect(jsonPath("$.clicksByDay.length()").value(2))
                .andExpect(jsonPath("$.clicksByDay[0].clicks").value(4))
                .andExpect(jsonPath("$.clicksByDay[0].uniqueVisitors").value(3))
                .andExpect(jsonPath("$.clicksByDay[1].clicks").value(1))
                .andExpect(jsonPath("$.topReferrers[0].key").value("news.example.com"))
                .andExpect(jsonPath("$.topReferrers[0].clicks").value(3))
                .andExpect(jsonPath("$.topReferrers.length()").value(3))
                .andExpect(jsonPath("$.devices[0].key").value("desktop"))
                .andExpect(jsonPath("$.devices[0].clicks").value(3))
                .andExpect(jsonPath("$.browsers[1].key").value("safari"))
                .andExpect(jsonPath("$.lastClickAt").exists());

        // A one-day window only sees today's click.
        mvc.perform(get("/api/v1/links/" + code + "/stats?days=1").header("X-Admin-Key", ADMIN))
                .andExpect(jsonPath("$.clicks").value(1))
                .andExpect(jsonPath("$.totalClicksAllTime").value(5));
    }

    @Test
    void statsRequireAdminKeyAndValidWindow() throws Exception {
        String code = createLink("stats-guard");
        mvc.perform(get("/api/v1/links/" + code + "/stats")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/links/" + code + "/stats?days=0").header("X-Admin-Key", ADMIN))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/links/" + code + "/stats?days=91").header("X-Admin-Key", ADMIN))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/links/missing-code/stats").header("X-Admin-Key", ADMIN))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/links/" + code + "/stats").header("X-Admin-Key", ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clicks").value(0))
                .andExpect(jsonPath("$.windowDays").value(30));
    }

    @Test
    void expiredLinksAreNotCounted() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\",\"alias\":\"short-lived\",\"expiresAt\":\""
                                + clock.instant().plus(Duration.ofMinutes(5)) + "\"}"))
                .andExpect(status().isCreated());
        clock.advance(Duration.ofMinutes(10));
        mvc.perform(get("/short-lived")).andExpect(status().isGone());
        recorder.flush();
        mvc.perform(get("/api/v1/links/short-lived/stats").header("X-Admin-Key", ADMIN))
                .andExpect(jsonPath("$.clicks").value(0));
    }
}
