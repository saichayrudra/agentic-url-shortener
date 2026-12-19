package com.agentic.orchestrator.agents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentic.orchestrator.context.ArtifactStore;
import com.agentic.orchestrator.graph.GraphLoader;
import com.agentic.orchestrator.llm.LlmResponse;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.graph.NodeSpec;
import com.agentic.orchestrator.workspace.Workspace;
import java.nio.file.Files;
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

    private AgentResult generate(String designFile, String modelText) throws Exception {
        Path run = Files.createTempDirectory(dir, "run");
        Path src = Files.createDirectories(run.resolve("project"));
        Files.writeString(src.resolve("README.md"), "demo");
        Workspace ws = Workspace.create(src, run.resolve("ws"));
        store.put("task:T1", Json.parse("{\"id\":\"T1\",\"design\":{\"files\":[{\"path\":\"" + designFile
                + "\",\"change\":\"modify\"}]}}"), "planner");
        NodeSpec spec = GraphLoader.loadDefault().node("code_generation").orElseThrow();
        spec.taskId = "T1";
        AgentContext ctx = new AgentContext(spec, 1, null, store, ws,
                (system, prompt, max) -> new LlmResponse(modelText, "m", "test", "test", "h", "live", 1, 1, 1),
                null, new RunState(), dir);
        return new CodeGenerationAgent().run(ctx);
    }

    @Test
    void aCodeTaskMayChangeNothingOnlyWhenItsDesignNamesNoProductionFile() throws Exception {
        // Seen live in scenario B: the design's only file was a test, and the model answered "edits": [].
        String noOp = "{\"summary\":\"no production change needed\",\"edits\":[]}";
        assertThat(generate("src/test/java/a/RedirectIT.java", noOp).edits).isEmpty();
        assertThatThrownBy(() -> generate("src/main/java/a/Redirect.java", noOp))
                .isInstanceOf(AgentOutputException.class).hasMessageContaining("src/main/java/a/Redirect.java");
        assertThatThrownBy(() -> generate("src/test/java/a/RedirectIT.java", "{\"summary\":\"s\"}"))
                .isInstanceOf(AgentOutputException.class).hasMessageContaining("edits");
    }
}
