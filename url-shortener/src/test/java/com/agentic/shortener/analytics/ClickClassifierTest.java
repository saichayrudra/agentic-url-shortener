package com.agentic.shortener.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ClickClassifierTest {

    static final String CHROME_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    static final String SAFARI_IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 "
            + "(KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    static final String EDGE = CHROME_DESKTOP + " Edg/131.0.0.0";
    static final String FIREFOX_IPAD = "Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) Firefox/120.0";

    @Test
    void classifiesBrowsersInPrecedenceOrder() {
        assertThat(ClickClassifier.browser(CHROME_DESKTOP)).isEqualTo("chrome");
        assertThat(ClickClassifier.browser(EDGE)).isEqualTo("edge");
        assertThat(ClickClassifier.browser(SAFARI_IPHONE)).isEqualTo("safari");
        assertThat(ClickClassifier.browser(FIREFOX_IPAD)).isEqualTo("firefox");
        assertThat(ClickClassifier.browser(null)).isEqualTo("other");
    }

    @Test
    void classifiesDevices() {
        assertThat(ClickClassifier.device(CHROME_DESKTOP)).isEqualTo("desktop");
        assertThat(ClickClassifier.device(SAFARI_IPHONE)).isEqualTo("mobile");
        assertThat(ClickClassifier.device(FIREFOX_IPAD)).isEqualTo("tablet");
        assertThat(ClickClassifier.device("")).isEqualTo("unknown");
    }

    @Test
    void detectsBotsAndMissingUserAgents() {
        assertThat(ClickClassifier.isBot("Googlebot/2.1 (+http://www.google.com/bot.html)")).isTrue();
        assertThat(ClickClassifier.isBot("curl/8.5.0")).isTrue();
        assertThat(ClickClassifier.isBot("Slackbot-LinkExpanding 1.0")).isTrue();
        assertThat(ClickClassifier.isBot(null)).isTrue();
        assertThat(ClickClassifier.isBot(CHROME_DESKTOP)).isFalse();
    }

    @Test
    void extractsReferrerHost() {
        assertThat(ClickClassifier.referrerHost("https://News.Example.com/story?id=1")).isEqualTo("news.example.com");
        assertThat(ClickClassifier.referrerHost(null)).isNull();
        assertThat(ClickClassifier.referrerHost("not a url at all")).isNull();
    }
}
