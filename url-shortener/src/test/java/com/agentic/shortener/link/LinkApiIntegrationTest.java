package com.agentic.shortener.link;

import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
class LinkApiIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    private String create(String body) throws Exception {
        return mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()
                .replaceAll(".*\"code\":\"([^\"]+)\".*", "$1");
    }

    @Test
    void createsLinkWithGeneratedCodeAndRedirects() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/docs\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", matchesPattern("/api/v1/links/[0-9A-Za-z]{7}")))
                .andExpect(jsonPath("$.code").value(matchesPattern("[0-9A-Za-z]{7}")))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.customAlias").value(false));

        String code = create("{\"url\":\"https://example.com/two\"}");
        mvc.perform(get("/" + code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/two"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void customAliasIsUsedAndConflictsAreRejected() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\",\"alias\":\"launch-2026\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("launch-2026"))
                .andExpect(jsonPath("$.shortUrl").value(endsWith("/launch-2026")))
                .andExpect(jsonPath("$.customAlias").value(true));

        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://other.example.com\",\"alias\":\"launch-2026\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("alias_conflict"));
    }

    @Test
    void reservedOrMalformedAliasIsRejected() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\",\"alias\":\"api\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_request"));
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\",\"alias\":\"a b\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidAndInternalUrlsAreRejected() throws Exception {
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"ftp://example.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_url"));
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"http://169.254.169.254/latest\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_url"));
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_request"));
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON).content("not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownCodeIs404() throws Exception {
        mvc.perform(get("/doesnotexist"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
        mvc.perform(get("/api/v1/links/doesnotexist")).andExpect(status().isNotFound());
    }

    @Test
    void expiredLinkIs410AndReportsExpiredStatus() throws Exception {
        String expiresAt = clock.instant().plus(Duration.ofHours(1)).toString();
        String code = create("{\"url\":\"https://example.com/sale\",\"expiresAt\":\"" + expiresAt + "\"}");
        mvc.perform(get("/" + code)).andExpect(status().isFound());

        clock.advance(Duration.ofHours(2));
        mvc.perform(get("/" + code))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("gone"));
        mvc.perform(get("/api/v1/links/" + code)).andExpect(jsonPath("$.status").value("EXPIRED"));
    }

    @Test
    void expiryInThePastIsRejected() throws Exception {
        String past = clock.instant().minus(Duration.ofMinutes(1)).toString();
        mvc.perform(post("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com\",\"expiresAt\":\"" + past + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void deactivationNeedsAdminKeyAndTakesEffectImmediately() throws Exception {
        String code = create("{\"url\":\"https://example.com/old\"}");
        // warm the redirect cache so the test proves eviction, not just a fresh lookup
        mvc.perform(get("/" + code)).andExpect(status().isFound());

        mvc.perform(delete("/api/v1/links/" + code)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/links/" + code).header("X-Admin-Key", "wrong")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/links/" + code).header("X-Admin-Key", "test-admin-key"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/" + code)).andExpect(status().isGone());
        mvc.perform(get("/api/v1/links/" + code)).andExpect(jsonPath("$.status").value("DEACTIVATED"));
    }

    @Test
    void healthEndpointIsUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}
