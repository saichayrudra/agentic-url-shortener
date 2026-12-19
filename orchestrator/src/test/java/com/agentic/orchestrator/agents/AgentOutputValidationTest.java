package com.agentic.orchestrator.agents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentic.orchestrator.context.ArtifactStore;
import com.agentic.orchestrator.graph.GraphLoader;
import com.agentic.orchestrator.llm.LlmResponse;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.util.Json;
import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Model answers are untrusted input: malformed or incomplete ones must be rejected, not used. */
class AgentOutputValidationTest {

    @TempDir
    Path dir;

    ArtifactStore store;

    @BeforeEach
    void setUp() {
        store = new ArtifactStore(dir.resolve("artifacts"), Clock.systemUTC());
        store.put("requirement_source", Json.parse("{\"version\":1,\"text\":\"make links safer\"}"), "human");
    }

    private AgentResult analyse(String modelText) {
        AgentContext ctx = new AgentContext(GraphLoader.loadDefault().node("requirement_analysis").orElseThrow(), 1,
                null, store, null,
                (system, prompt, max) -> new LlmResponse(modelText, "m", "test", "test", "h", "live", 1, 1, 1),
                null, new RunState(), dir);
        return new RequirementAnalysisAgent().run(ctx);
    }

    @Test
    void proseWithoutJsonIsRejected() {
        assertThatThrownBy(() -> analyse("I think the links should be safer."))
                .isInstanceOf(AgentOutputException.class).hasMessageContaining("unusable output");
    }

    @Test
    void missingFieldsAndBadCriteriaAreRejected() {
        assertThatThrownBy(() -> analyse("{\"title\":\"t\",\"summary\":\"s\",\"changeType\":\"greenfield\"}"))
                .isInstanceOf(AgentOutputException.class).hasMessageContaining("acceptanceCriteria");
        assertThatThrownBy(() -> analyse("""
                {"title":"t","summary":"s","changeType":"greenfield",
                 "acceptanceCriteria":[{"id":"AC1","text":"a"},{"id":"AC1","text":"b"}]}"""))
                .isInstanceOf(AgentOutputException.class).hasMessageContaining("unique id");
        assertThatThrownBy(() -> analyse("""
                {"title":"t","summary":"s","changeType":"greenfield","acceptanceCriteria":[{"id":"first","text":"a"}]}"""))
                .isInstanceOf(AgentOutputException.class);
    }

    @Test
    void validAnswerInsideProseIsExtractedAndNormalised() {
        AgentResult r = analyse("""
                Here is the analysis:
                ```json
                {"title":"t","summary":"s","changeType":"greenfield",
                 "acceptanceCriteria":[{"id":"AC1","text":"creating a link returns 201"}],
                 "decisions":[{"decision":"d","rationale":"r","alternatives":["x"]}]}
                ```""");
        assertThat(r.artifacts.get("requirements").path("requirementVersion").asInt()).isEqualTo(1);
        assertThat(r.artifacts.get("requirements").has("openQuestions")).isTrue();
        assertThat(r.artifacts.get("requirements").has("decisions")).isFalse();
        assertThat(r.decisions).hasSize(1);
    }
}
