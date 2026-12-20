package com.agentic.orchestrator.graph;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentic.orchestrator.agents.AgentRegistry;
import com.agentic.orchestrator.gates.Gates;
import com.agentic.orchestrator.util.Json;
import java.util.List;
import org.junit.jupiter.api.Test;

class GraphValidatorTest {

    private final GraphValidator validator = new GraphValidator(AgentRegistry.standard().names(), new Gates().names());

    @Test
    void defaultGraphIsValidWithParallelWaves() {
        GraphValidator.Result r = validator.validate(GraphLoader.loadDefault());
        assertThat(r.errors()).isEmpty();
        assertThat(r.waves().get(0)).containsExactlyInAnyOrder("requirement_analysis", "codebase_scan");
        assertThat(r.waves()).contains(List.of("code_generation", "testing"));
        assertThat(r.waves().getLast()).containsExactly("release_readiness");
    }

    @Test
    void detectsCycles() {
        GraphSpec g = GraphLoader.loadDefault();
        g.node("requirement_analysis").orElseThrow().dependsOn.add("design");
        assertThat(validator.validate(g).errors()).anyMatch(e -> e.contains("cycle"));
    }

    @Test
    void detectsMissingDependencyUnknownAgentAndGate() {
        GraphSpec g = GraphLoader.loadDefault();
        g.node("planning").orElseThrow().dependsOn.add("nope");
        g.node("testing").orElseThrow().agent = "ghost";
        g.node("design").orElseThrow().exitGates.add("vibes_ok");
        List<String> errors = validator.validate(g).errors();
        assertThat(errors).anyMatch(e -> e.contains("missing node 'nope'"));
        assertThat(errors).anyMatch(e -> e.contains("unknown agent 'ghost'"));
        assertThat(errors).anyMatch(e -> e.contains("unknown gate 'vibes_ok'"));
    }

    @Test
    void highImpactNodeMustHaveHumanApproval() {
        GraphSpec g = GraphLoader.loadDefault();
        g.node("release_readiness").orElseThrow().approval = ApprovalPolicy.NONE;
        assertThat(validator.validate(g).errors()).anyMatch(e -> e.contains("HIGH impact but has no human approval"));
    }

    @Test
    void inputsMustBeProducedUpstream() {
        GraphSpec g = GraphLoader.loadDefault();
        g.node("planning").orElseThrow().inputs.add("design");
        assertThat(validator.validate(g).errors()).anyMatch(e -> e.contains("reads 'design'"));
    }

    @Test
    void expandedTaskGraphIsValidatedTheSameWay() {
        GraphSpec g = GraphLoader.loadDefault();
        var plan = Json.parse("""
                {"tasks":[{"id":"T1","dependsOn":["T2"]},{"id":"T2","dependsOn":["T1"]}]}""");
        GraphSpec expanded = TaskExpander.expand(g, plan);
        assertThat(expanded.node("code_generation")).isEmpty();
        assertThat(expanded.node("build_and_test").orElseThrow().dependsOn)
                .contains("code_generation:T1", "code_generation:T2");
        assertThat(validator.validate(expanded).errors()).anyMatch(e -> e.contains("cycle"));

        var ok = Json.parse("""
                {"tasks":[{"id":"T1","dependsOn":[]},{"id":"T2","dependsOn":["T1"]}]}""");
        GraphValidator.Result r = validator.validate(TaskExpander.expand(g, ok));
        assertThat(r.errors()).isEmpty();
        assertThat(r.waves()).anySatisfy(w -> assertThat(w).contains("code_generation:T1", "testing"));
    }
}
