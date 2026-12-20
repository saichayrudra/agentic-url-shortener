package com.agentic.orchestrator.gates;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentic.orchestrator.agents.AgentRegistry;
import com.agentic.orchestrator.agents.AgentResult;
import com.agentic.orchestrator.context.ArtifactStore;
import com.agentic.orchestrator.failure.FailureClass;
import com.agentic.orchestrator.graph.GraphLoader;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.GraphValidator;
import com.agentic.orchestrator.state.ApprovalRecord;
import com.agentic.orchestrator.state.NodeState;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.time.Clock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** One passing and one failing case per governance gate that does not need a build or workspace. */
class GatesTest {

    @TempDir
    Path dir;

    final Gates gates = new Gates();
    final GraphSpec graph = GraphLoader.loadDefault();
    ArtifactStore store;
    RunState run;

    @BeforeEach
    void setUp() {
        store = new ArtifactStore(dir.resolve("artifacts"), Clock.systemUTC());
        run = new RunState();
    }

    private GateResult check(String gate, String node, AgentResult pending) {
        GraphValidator validator = new GraphValidator(AgentRegistry.standard().names(), gates.names());
        return gates.check(gate, new GateContext(graph.node(node).orElseThrow(), pending, null, store, null, null, run,
                graph, validator, dir));
    }

    private static AgentResult producing(String name, String json) {
        return new AgentResult().artifact(name, Json.parse(json));
    }

    private static JsonNode requirements() {
        return Json.parse("""
                {"summary":"s","acceptanceCriteria":[{"id":"AC1","text":"creating a link returns 201"},
                                                      {"id":"AC2","text":"unknown codes return 404"}],
                 "openQuestions":[]}""");
    }

    @Test
    void requirementsMustBeTestableAndFreeOfBlockingQuestions() {
        assertThat(check("requirements_schema", "requirement_analysis", new AgentResult().artifact("requirements", requirements())).passed()).isTrue();
        assertThat(check("requirements_schema", "requirement_analysis",
                producing("requirements", "{\"summary\":\"s\",\"acceptanceCriteria\":[{\"id\":\"AC1\",\"text\":\"fast\"}]}"))
                .message()).contains("too vague");

        GateResult blocked = check("no_blocking_questions", "requirement_analysis", producing("requirements", """
                {"openQuestions":[{"id":"Q1","question":"which mechanism?","blocking":true},
                                  {"id":"Q2","question":"colour?","blocking":false}]}"""));
        assertThat(blocked.passed()).isFalse();
        assertThat(blocked.failure().failureClass()).isEqualTo(FailureClass.CLARIFICATION_NEEDED);
        assertThat(blocked.failure().message()).startsWith("1 blocking");
    }

    @Test
    void planMustCoverEveryCriterionAndStayInsideCodePaths() {
        store.put("requirements", requirements(), "test");
        assertThat(check("task_graph_valid", "planning", producing("task_plan", """
                {"tasks":[{"id":"T1","dependsOn":[],"acceptanceCriteria":["AC1","AC2"],"files":["src/main/java/A.java"]}]}""")).passed())
                .isTrue();
        GateResult bad = check("task_graph_valid", "planning", producing("task_plan", """
                {"tasks":[{"id":"T1","dependsOn":[],"acceptanceCriteria":["AC1"],"files":["pom.xml"]}]}"""));
        assertThat(bad.passed()).isFalse();
        assertThat(bad.message()).contains("no task implements [AC2]").contains("outside");
        GateResult cycle = check("task_graph_valid", "planning", producing("task_plan", """
                {"tasks":[{"id":"T1","dependsOn":["T2"],"acceptanceCriteria":["AC1"],"files":["src/main/java/A.java"]},
                          {"id":"T2","dependsOn":["T1"],"acceptanceCriteria":["AC2"],"files":["src/main/java/B.java"]}]}"""));
        assertThat(cycle.passed()).isFalse();
    }

    @Test
    void testFailuresAreClassifiedAndPointAtTheOwningCriterion() {
        store.put("test_plan", Json.parse("{\"mappings\":[{\"ac\":\"AC2\",\"tests\":[\"a.LinkTest#unknown\"]}]}"), "test");
        GateResult failing = check("tests_pass", "build_and_test", producing("test_report", """
                {"compileErrors":[],"tests":[{"id":"a.LinkTest#unknown","status":"failed","message":"expected 404"},
                                             {"id":"a.LinkTest#create","status":"passed"}]}"""));
        assertThat(failing.failure().failureClass()).isEqualTo(FailureClass.TEST_FAILURE);
        assertThat(failing.failure().ownerHints()).contains("test:a.LinkTest#unknown", "ac:AC2");

        GateResult testCompile = check("tests_pass", "build_and_test", producing("test_report",
                "{\"compileErrors\":[\"src/test/java/a/LinkTest.java:3: cannot find symbol\"],\"tests\":[]}"));
        assertThat(testCompile.failure().failureClass()).isEqualTo(FailureClass.COMPILE_TEST);
        GateResult mainCompile = check("tests_pass", "build_and_test", producing("test_report",
                "{\"compileErrors\":[\"src/main/java/a/Link.java:3: ';' expected\"],\"tests\":[]}"));
        assertThat(mainCompile.failure().failureClass()).isEqualTo(FailureClass.COMPILE_MAIN);

        assertThat(check("tests_pass", "build_and_test", producing("test_report",
                "{\"testsRun\":1,\"success\":true,\"compileErrors\":[],\"tests\":[{\"id\":\"a.LinkTest#create\",\"status\":\"passed\"}]}")).passed()).isTrue();
    }

    @Test
    void blockingReviewFindingsAndMissingDocsFail() {
        assertThat(check("no_blocking_findings", "code_review", producing("review",
                "{\"findings\":[{\"severity\":\"major\",\"rule\":\"todo\",\"target\":\"x\",\"message\":\"m\"}]}")).passed()).isTrue();
        GateResult blocked = check("no_blocking_findings", "code_review", producing("review",
                "{\"findings\":[{\"severity\":\"blocking\",\"rule\":\"ac-untested\",\"target\":\"AC2\",\"message\":\"no passing test\"}]}"));
        assertThat(blocked.failure().failureClass()).isEqualTo(FailureClass.REVIEW_BLOCKING);
        assertThat(blocked.failure().ownerHints()).containsExactly("ac:AC2");

        assertThat(check("docs_updated", "documentation", new AgentResult()).passed()).isFalse();
        AgentResult docs = new AgentResult();
        docs.edits.add(FileEdit.create("docs/x.md", "# x"));
        assertThat(check("docs_updated", "documentation", docs).passed()).isTrue();
    }

    @Test
    void releaseNeedsCurrentApprovalsAndAGoReport() {
        NodeState design = new NodeState();
        design.id = "design";
        design.approvalStatus = "APPROVED";
        design.approvalId = "APR-1";
        ApprovalRecord apr = new ApprovalRecord();
        apr.id = "APR-1";
        apr.status = ApprovalRecord.Status.APPROVED;
        run.nodes.put("design", design);
        run.approvals.add(apr);
        assertThat(check("approvals_current", "release_readiness", null).passed()).isTrue();
        apr.status = ApprovalRecord.Status.STALE;
        assertThat(check("approvals_current", "release_readiness", null).message()).contains("APR-1 is STALE");

        assertThat(check("release_criteria_met", "release_readiness", producing("release_report",
                "{\"recommendation\":\"GO\",\"checks\":[]}")).passed()).isTrue();
        assertThat(check("release_criteria_met", "release_readiness", producing("release_report",
                "{\"recommendation\":\"NO_GO\",\"checks\":[{\"id\":\"tests-green\",\"passed\":false,\"detail\":\"1 failure\"}]}"))
                .message()).contains("tests-green");
    }
}
