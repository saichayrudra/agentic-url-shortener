package com.agentic.orchestrator.failure;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentic.orchestrator.failure.RouteDecision.Action;
import com.agentic.orchestrator.graph.GraphLoader;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.NodeSpec;
import com.agentic.orchestrator.graph.TaskExpander;
import com.agentic.orchestrator.state.NodeState;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.util.Json;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FailureRouterTest {

    final GraphSpec graph = TaskExpander.expand(GraphLoader.loadDefault(),
            Json.parse("{\"tasks\":[{\"id\":\"T1\"},{\"id\":\"T2\"}]}"));
    final FailureRouter router = new FailureRouter(hints -> hints.contains("ac:AC2")
            ? Set.of("code_generation:T2") : Set.of());
    final RunState run = new RunState();

    private RouteDecision route(Failure f, String nodeId, int attempts) {
        NodeSpec spec = graph.node(nodeId).orElseThrow();
        NodeState ns = new NodeState();
        ns.attempts = attempts;
        run.failureSignatures.merge(f.signature(), 1, Integer::sum);
        return router.route(f, spec, ns, run, graph);
    }

    @Test
    void transientFailuresRetryThenStop() {
        Failure f = Failure.of(FailureClass.AGENT_OUTPUT_INVALID, "bad json");
        assertThat(route(f, "planning", 1).action()).isEqualTo(Action.RETRY_SAME);
        assertThat(route(f, "planning", 3).action()).isEqualTo(Action.SAFE_STOP);
    }

    @Test
    void exhaustedNodeWithFallbackUsesIt() {
        Failure f = Failure.of(FailureClass.AGENT_ERROR, "boom");
        assertThat(route(f, "documentation", 2).action()).isEqualTo(Action.FALLBACK);
    }

    @Test
    void testFailureRoutesToOwningTaskThenStopsWhenRepeated() {
        Failure f = Failure.of(FailureClass.TEST_FAILURE, "1 failed", "demo.T#b", List.of("ac:AC2"));
        RouteDecision first = route(f, "build_and_test", 1);
        assertThat(first.action()).isEqualTo(Action.ROUTE_BACK);
        assertThat(first.targets()).containsExactly("code_generation:T2");
        assertThat(route(f, "build_and_test", 2).action()).isEqualTo(Action.SAFE_STOP);
    }

    @Test
    void unknownOwnerRoutesToAllCodeTasks() {
        Failure f = Failure.of(FailureClass.TEST_FAILURE, "x", "other", List.of("ac:AC9"));
        assertThat(route(f, "build_and_test", 1).targets()).containsExactly("code_generation:T1", "code_generation:T2");
    }

    @Test
    void testCompileErrorsGoToTheTestingStage() {
        Failure f = Failure.of(FailureClass.COMPILE_TEST, "x", "sig", List.of());
        RouteDecision d = route(f, "build_and_test", 1);
        assertThat(d.action()).isEqualTo(Action.ROUTE_BACK);
        assertThat(d.targets()).containsExactly("testing");
    }

    @Test
    void clarificationEscalatesAndBudgetsStop() {
        assertThat(route(Failure.of(FailureClass.CLARIFICATION_NEEDED, "q"), "requirement_analysis", 1).action())
                .isEqualTo(Action.ESCALATE_HUMAN);
        assertThat(route(Failure.of(FailureClass.RECORDING_MISSING, "none"), "planning", 1).action())
                .isEqualTo(Action.SAFE_STOP);
        assertThat(route(Failure.of(FailureClass.RECORDING_STALE, "prompt changed"), "planning", 1).action())
                .isEqualTo(Action.SAFE_STOP);
        assertThat(route(Failure.of(FailureClass.LLM_CONFIG, "API error 401"), "planning", 1).action())
                .isEqualTo(Action.SAFE_STOP); // a bad key is not retried
        run.routeBacks = graph.budgets.maxRouteBacks;
        assertThat(route(Failure.of(FailureClass.TEST_FAILURE, "x", "new", List.of("ac:AC2")), "build_and_test", 1)
                .rule()).isEqualTo("budget.routebacks");
    }
}
