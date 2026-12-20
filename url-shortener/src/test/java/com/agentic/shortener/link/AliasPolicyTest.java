package com.agentic.shortener.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AliasPolicyTest {

    @Test
    void acceptsValidAliases() {
        assertThat(AliasPolicy.violation("my-launch_2026")).isNull();
    }

    @Test
    void rejectsBadShapes() {
        assertThat(AliasPolicy.violation("ab")).isNotNull();
        assertThat(AliasPolicy.violation("has space")).isNotNull();
        assertThat(AliasPolicy.violation("a".repeat(33))).isNotNull();
        assertThat(AliasPolicy.violation("emoji\u2603")).isNotNull();
    }

    @Test
    void rejectsReservedWordsCaseInsensitively() {
        assertThat(AliasPolicy.violation("API")).contains("reserved");
        assertThat(AliasPolicy.violation("actuator")).contains("reserved");
    }
}
