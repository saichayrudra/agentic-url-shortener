package com.agentic.orchestrator.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentic.orchestrator.util.Json;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayLlmClientTest {

    @TempDir
    Path dir;

    private final LlmRequest request = new LlmRequest("planning", "planning", 1, "system", "prompt", 100);

    private void cassette(String hash) {
        Cassette c = new Cassette();
        c.key = "planning/1";
        c.provenance = hash == null ? "authored-offline" : "recorded-live";
        c.promptSha256 = hash;
        c.response = Json.object().put("ok", true);
        Json.writePretty(dir.resolve("planning/1.json"), c);
    }

    @Test
    void recordedPromptMustMatch() {
        cassette(Json.sha256("system\n\nprompt"));
        assertThat(new ReplayLlmClient(List.of(dir)).complete(request).promptCheck()).isEqualTo("matched");

        cassette(Json.sha256("an older prompt"));
        assertThatThrownBy(() -> new ReplayLlmClient(List.of(dir)).complete(request))
                .isInstanceOfSatisfying(LlmException.class,
                        e -> assertThat(e.kind()).isEqualTo(LlmException.Kind.RECORDING_STALE));
    }

    @Test
    void authoredRecordingsAreMarkedUnverifiedAndMissingOnesStopTheRun() {
        cassette(null);
        LlmResponse r = new ReplayLlmClient(List.of(dir)).complete(request);
        assertThat(r.promptCheck()).isEqualTo("unverified");
        assertThat(r.provenance()).isEqualTo("authored-offline");

        LlmRequest other = new LlmRequest("design", "design", 1, "s", "p", 100);
        assertThatThrownBy(() -> new ReplayLlmClient(List.of(dir)).complete(other))
                .isInstanceOfSatisfying(LlmException.class, e -> {
                    assertThat(e.kind()).isEqualTo(LlmException.Kind.RECORDING_MISSING);
                    assertThat(e.retryable()).isFalse();
                });
    }
}
