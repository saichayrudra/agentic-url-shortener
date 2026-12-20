package com.agentic.orchestrator.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentic.orchestrator.Main;
import com.agentic.orchestrator.audit.AuditEvent;
import com.agentic.orchestrator.audit.AuditLog;
import com.agentic.orchestrator.state.NodeStatus;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.state.RunStatus;
import com.agentic.orchestrator.state.StateStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the committed scenarios through the real CLI against the real url-shortener module, with
 * real Maven builds and test runs. Slow (about a minute), so it runs only with -Pscenarios.
 */
@Tag("scenario")
class ScenarioEndToEndTest {

    private static final Path REPO = Path.of("..").toAbsolutePath().normalize();

    @TempDir
    Path runs;

    private int run(String scenario, String runId, String... extra) {
        List<String> args = new java.util.ArrayList<>(List.of("run", "--scenario", REPO.resolve("scenarios/" + scenario).toString(),
                "--source", REPO.resolve("url-shortener").toString(), "--runs", runs.toString(), "--run-id", runId));
        args.addAll(List.of(extra));
        return Main.run(args.toArray(String[]::new));
    }

    private List<AuditEvent> events(String runId) {
        return AuditLog.read(runs.resolve(runId).resolve(AuditLog.FILE));
    }

    private long count(String runId, String type) {
        return events(runId).stream().filter(e -> e.type().equals(type)).count();
    }

    @Test
    void scenarioA_greenfieldCompletesWithAllAcceptanceTestsGreen() {
        assertThat(run("A-greenfield", "A")).isZero();
        RunState s = StateStore.load(runs.resolve("A"));
        assertThat(s.status).isEqualTo(RunStatus.COMPLETED);
        assertThat(s.node("code_generation:T2").dependsOn).contains("code_generation:T1");
        assertThat(AuditLog.verify(runs.resolve("A").resolve(AuditLog.FILE)).valid()).isTrue();
        assertThat(Files.exists(runs.resolve("A/release.patch"))).isTrue();
    }

    @Test
    void scenarioB_brownfieldRecoversFromARegressionByRoutingBack() {
        assertThat(run("B-brownfield", "B")).isZero();
        RunState s = StateStore.load(runs.resolve("B"));
        assertThat(s.node("design").attempts).isEqualTo(2); // rejected once by the tech lead
        assertThat(s.node("code_generation:T2").attempts).isEqualTo(2); // routed back after the failing test
        assertThat(s.node("code_generation:T1").attempts).isEqualTo(1); // its work was kept
        assertThat(count("B", "rollback")).isEqualTo(1);
        assertThat(events("B")).anyMatch(e -> e.type().equals("node_failed")
                && e.data().path("class").asText().equals("TEST_FAILURE"));
    }

    @Test
    void scenarioB_persistentDefectSafeStopsToTheBaseline() {
        assertThat(run("B-brownfield", "Bf", "--fault", "persistent-defect")).isEqualTo(2);
        RunState s = StateStore.load(runs.resolve("Bf"));
        assertThat(s.status).isEqualTo(RunStatus.SAFE_STOPPED);
        assertThat(s.stopReason).contains("not converging");
        assertThat(count("Bf", "safe_stop")).isEqualTo(1);
    }

    @Test
    void scenarioC_ambiguousWaitsForClarificationAndReplansSelectively() {
        assertThat(run("C-ambiguous", "C")).isZero();
        RunState s = StateStore.load(runs.resolve("C"));
        assertThat(s.requirementVersion).isEqualTo(3); // clarification, then amendment
        assertThat(s.node("code_generation:T1").attempts).isEqualTo(1);
        assertThat(s.node("code_generation:T2").attempts).isEqualTo(1);
        assertThat(s.node("code_generation:T3").status).isEqualTo(NodeStatus.SUCCEEDED);
        assertThat(count("C", "approval_stale")).isEqualTo(1);
        assertThat(events("C")).noneMatch(e -> e.type().equals("node_invalidated")
                && e.nodeId() != null && e.nodeId().startsWith("code_generation:"));
    }

    @Test
    void manualDecisionsPauseUntilAHumanApprovesThroughTheCli() {
        assertThat(run("A-greenfield", "Am", "--decisions", "manual")).isEqualTo(3);
        RunState paused = StateStore.load(runs.resolve("Am"));
        String approvalId = paused.approvals.getLast().id;
        assertThat(Main.run(new String[] {"approve", runs.resolve("Am").toString(), approvalId, "--by", "tester"})).isZero();
        assertThat(Main.run(new String[] {"resume", runs.resolve("Am").toString()})).isZero();
        assertThat(StateStore.load(runs.resolve("Am")).status).isEqualTo(RunStatus.COMPLETED);
    }
}
