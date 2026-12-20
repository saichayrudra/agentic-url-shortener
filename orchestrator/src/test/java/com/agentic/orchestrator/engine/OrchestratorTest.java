package com.agentic.orchestrator.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentic.orchestrator.audit.AuditEvent;
import com.agentic.orchestrator.audit.AuditLog;
import com.agentic.orchestrator.graph.Impact;
import com.agentic.orchestrator.metrics.MetricsCalculator;
import com.agentic.orchestrator.metrics.RunMetrics;
import com.agentic.orchestrator.state.ApprovalRecord;
import com.agentic.orchestrator.state.NodeStatus;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.state.RunStatus;
import com.agentic.orchestrator.state.StateStore;
import com.agentic.orchestrator.support.FakeBuildRunner;
import com.agentic.orchestrator.support.TestHarness;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OrchestratorTest {

    @TempDir
    Path tmp;

    TestHarness h;

    static final String RELEASE_OK = """
            decisions:
              - node: release_readiness
                kind: RELEASE
                decision: APPROVE
                by: release-manager
            """;

    @BeforeEach
    void setUp() {
        h = new TestHarness(tmp);
    }

    private List<AuditEvent> events(Orchestrator o) {
        return AuditLog.read(o.runDir().resolve(AuditLog.FILE));
    }

    private long count(Orchestrator o, String type, String node) {
        return events(o).stream().filter(e -> e.type().equals(type) && (node == null || node.equals(e.nodeId())))
                .count();
    }

    @Test
    void happyPathRunsInParallelPassesGatesAndReleases() {
        h.decisions(RELEASE_OK);
        Orchestrator o = h.create("happy", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.COMPLETED);

        RunState s = o.state();
        assertThat(s.nodes.values()).allMatch(n -> n.status == NodeStatus.SUCCEEDED || n.status == NodeStatus.SKIPPED);
        assertThat(s.nodes).containsKeys("code_generation:T1", "code_generation:T2");
        assertThat(s.node("code_generation").status).isEqualTo(NodeStatus.SKIPPED);
        assertThat(s.releaseTag).isEqualTo("release-happy");
        assertThat(Files.exists(o.runDir().resolve("release.patch"))).isTrue();
        assertThat(AuditLog.verify(o.runDir().resolve(AuditLog.FILE)).valid()).isTrue();
        assertThat(count(o, "graph_expanded", null)).isEqualTo(1);
        assertThat(count(o, "approval_requested", "release_readiness")).isEqualTo(1);

        RunMetrics m = MetricsCalculator.fromRunDir(o.runDir());
        assertThat(m.outcome()).isEqualTo("COMPLETED");
        assertThat(m.successRate()).isEqualTo(1.0);
        assertThat(m.rollbacks()).isZero();
        assertThat(Files.exists(o.runDir().resolve("report.md"))).isTrue();
        // the released patch contains the generated code, tests and docs
        assertThat(o.runDir().resolve("release.patch")).content()
                .contains("Feature.java", "FeatureTest.java", "docs/feature.md");
    }

    @Test
    void failingTestRoutesBackOnlyToOwningTaskRollsBackAndRecovers() {
        h.decisions(RELEASE_OK);
        h.build.scripted.add(FakeBuildRunner.failing("demo.FeatureTest#b"));
        Orchestrator o = h.create("recover", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.COMPLETED);

        RunState s = o.state();
        assertThat(s.node("code_generation:T1").attempts).isEqualTo(1);
        assertThat(s.node("code_generation:T2").attempts).isEqualTo(2);
        assertThat(events(o)).anySatisfy(e -> {
            assertThat(e.type()).isEqualTo("route_decision");
            assertThat(e.data().path("targets").toString()).isEqualTo("[\"code_generation:T2\"]");
        });
        assertThat(count(o, "rollback", "code_generation:T2")).isEqualTo(1);
        RunMetrics m = MetricsCalculator.fromRunDir(o.runDir());
        assertThat(m.incidents()).isEqualTo(1);
        assertThat(m.recoveredIncidents()).isEqualTo(1);
        assertThat(m.mttrMillis()).isNotNull();
        assertThat(m.routeBacks()).isEqualTo(1);
    }

    @Test
    void routeBackRevertsDependentTasksAtOnceNewestFirst() {
        // Found live (scenario B): T1 was reverted while T2, built on T1, kept its commit, so the
        // workspace no longer compiled and an unrelated task was blamed.
        h.t2DependsOnT1 = true;
        h.decisions(RELEASE_OK);
        h.build.scripted.add(FakeBuildRunner.failing("demo.FeatureTest#a")); // owned by T1
        Orchestrator o = h.create("dependents", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.COMPLETED);

        List<AuditEvent> ev = events(o);
        int route = 0;
        while (!ev.get(route).type().equals("route_decision")) {
            route++;
        }
        assertThat(ev.get(route).data().path("targets").toString()).isEqualTo("[\"code_generation:T1\"]");
        // the very next events revert T2 (newest) and then T1, before anything re-runs
        assertThat(ev.get(route + 1).type()).isEqualTo("rollback");
        assertThat(ev.get(route + 1).nodeId()).isEqualTo("code_generation:T2");
        assertThat(ev.get(route + 2).type()).isEqualTo("rollback");
        assertThat(ev.get(route + 2).nodeId()).isEqualTo("code_generation:T1");
        assertThat(o.state().node("code_generation:T1").attempts).isEqualTo(2);
        assertThat(o.state().node("code_generation:T2").attempts).isEqualTo(2);
    }

    @Test
    void sameFailureTwiceSafeStopsAndRestoresBaseline() {
        h.build.always = FakeBuildRunner.failing("demo.FeatureTest#a");
        Orchestrator o = h.create("stop", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.SAFE_STOPPED);

        RunState s = o.state();
        assertThat(s.stopReason).contains("not converging");
        Path ws = o.runDir().resolve("workspace");
        assertThat(ws.resolve("src/main/java/demo/Feature.java")).doesNotExist();
        assertThat(ws.resolve("src/test/java/demo/FeatureTest.java")).doesNotExist();
        assertThat(count(o, "safe_stop", null)).isEqualTo(1);
        assertThat(h.build.testRuns).isEqualTo(2);
        RunMetrics m = MetricsCalculator.fromRunDir(o.runDir());
        assertThat(m.outcome()).isEqualTo("SAFE_STOPPED");
        assertThat(m.recoveredIncidents()).isZero();
    }

    @Test
    void highRiskDesignPausesForHumanAndResumesInANewProcess() {
        h.designRisk = Impact.HIGH;
        Orchestrator first = h.create("pause", "manual");
        assertThat(first.run()).isEqualTo(RunStatus.PAUSED);
        Path runDir = first.runDir();
        RunState s = StateStore.load(runDir);
        ApprovalRecord pending = s.approvals.getFirst();
        assertThat(pending.nodeId).isEqualTo("design");
        assertThat(pending.status).isEqualTo(ApprovalRecord.Status.PENDING);
        assertThat(s.nodes.get("testing").status).isEqualTo(NodeStatus.PENDING); // nothing built on unapproved design

        approve(runDir, pending.id, "tech-lead");
        Orchestrator second = h.resume("pause");
        assertThat(second.run()).isEqualTo(RunStatus.PAUSED); // now waiting for release sign-off
        RunState s2 = StateStore.load(runDir);
        ApprovalRecord release = s2.approvals.stream().filter(a -> a.kind == ApprovalRecord.Kind.RELEASE).findFirst()
                .orElseThrow();
        approve(runDir, release.id, "release-manager");
        assertThat(h.resume("pause").run()).isEqualTo(RunStatus.COMPLETED);
        assertThat(AuditLog.verify(runDir.resolve(AuditLog.FILE)).valid()).isTrue();
        RunMetrics m = MetricsCalculator.fromRunDir(runDir);
        assertThat(m.approvalsRequested()).isEqualTo(2);
        assertThat(m.humanWaitMillis()).isPositive();
    }

    private void approve(Path runDir, String id, String by) {
        RunState s = StateStore.load(runDir);
        ApprovalRecord rec = s.approval(id);
        rec.status = ApprovalRecord.Status.APPROVED;
        rec.decidedBy = by;
        rec.source = "test";
        AuditLog audit = new AuditLog(runDir, Clock.systemUTC(), s.runId, s.workflowId, () -> s.requirementVersion);
        Orchestrator.recordDecision(audit, rec);
        StateStore.save(runDir, s);
    }

    @Test
    void ambiguityEscalatesToAHumanAndTheAnswerReplans() {
        h.ambiguous = true;
        h.decisions(RELEASE_OK + """
                  - node: requirement_analysis
                    kind: CLARIFICATION
                    by: product-owner
                    answers: {Q1: "behaviour a"}
                """);
        Orchestrator o = h.create("clarify", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.COMPLETED);
        assertThat(o.state().requirementVersion).isEqualTo(2);
        assertThat(o.state().node("requirement_analysis").attempts).isEqualTo(2);
        assertThat(count(o, "requirement_changed", null)).isEqualTo(1);
        assertThat(events(o)).anyMatch(e -> e.type().equals("node_failed")
                && e.data().path("class").asText().equals("CLARIFICATION_NEEDED"));
    }

    @Test
    void amendmentReplansOnlyAffectedWorkAndStalesTheDesignApproval() {
        h.designRisk = Impact.HIGH;
        h.decisions("""
                decisions:
                  - {node: design, kind: CHANGE_APPROVAL, decision: APPROVE, by: tech-lead}
                  - {node: design, kind: CHANGE_APPROVAL, decision: APPROVE, by: tech-lead}
                  - {node: release_readiness, kind: RELEASE, decision: APPROVE, by: release-manager}
                amendments:
                  - afterNode: code_generation
                    by: product-owner
                    text: also treat deactivated links like expired ones
                """);
        Orchestrator o = h.create("amend", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.COMPLETED);
        RunState s = o.state();
        assertThat(s.requirementVersion).isEqualTo(2);
        // T1's slice (AC1) did not change, so its work was kept; T2 owns AC2, which changed.
        assertThat(s.node("code_generation:T1").attempts).isEqualTo(1);
        assertThat(s.node("code_generation:T2").attempts).isEqualTo(2);
        assertThat(count(o, "node_invalidated", "code_generation:T2")).isEqualTo(1);
        assertThat(count(o, "node_invalidated", "code_generation:T1")).isZero();
        assertThat(count(o, "node_invalidated", "codebase_scan")).isZero();
        // the design re-ran with the same content, so its approval was reused, not asked again
        assertThat(count(o, "approval_reused", "design") + count(o, "approval_stale", "design")).isEqualTo(1);
    }

    @Test
    void approvalGoesStaleWhenTheApprovedContentChanges() {
        h.designRisk = Impact.HIGH;
        h.decisions("""
                decisions:
                  - {node: design, kind: CHANGE_APPROVAL, decision: REJECT, by: tech-lead, comment: "split the classes"}
                  - {node: design, kind: CHANGE_APPROVAL, decision: APPROVE, by: tech-lead}
                  - {node: release_readiness, kind: RELEASE, decision: APPROVE, by: release-manager}
                """);
        Orchestrator o = h.create("reject", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.COMPLETED);
        assertThat(o.state().node("design").attempts).isEqualTo(2);
        assertThat(events(o)).anyMatch(e -> e.type().equals("node_failed")
                && e.data().path("class").asText().equals("APPROVAL_REJECTED"));
        assertThat(o.state().approvals.stream().filter(a -> a.nodeId.equals("design")).map(a -> a.status))
                .containsExactly(ApprovalRecord.Status.REJECTED, ApprovalRecord.Status.APPROVED);
    }

    @Test
    void policyViolationIsRetriedWithFeedbackThenSafeStops() {
        h.secretInT1 = true;
        Orchestrator o = h.create("policy", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.SAFE_STOPPED);
        assertThat(o.state().node("code_generation:T1").attempts).isEqualTo(2);
        assertThat(o.state().node("code_generation:T1").lastFailureClass).isEqualTo("POLICY_BLOCKED");
        assertThat(events(o)).anyMatch(e -> e.type().equals("node_started") && "code_generation:T1".equals(e.nodeId())
                && e.data().path("feedback").asText().contains("secret"));
    }

    @Test
    void documentationFallsBackToTemplateAndIsMarkedDegraded() {
        h.docsAlwaysFail = true;
        h.decisions(RELEASE_OK);
        Orchestrator o = h.create("fallback", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.COMPLETED);
        assertThat(o.state().node("documentation").degraded).isTrue();
        assertThat(o.state().node("documentation").attempts).isEqualTo(3);
        assertThat(MetricsCalculator.fromRunDir(o.runDir()).fallbacks()).isEqualTo(1);
        assertThat(o.runDir().resolve("workspace/docs/changes/fallback.md")).exists();
    }

    @Test
    void nodeTimeoutIsRetriedAndThenStopsSafely() {
        h.graph.node("planning").orElseThrow().timeoutSeconds = 1;
        h.graph.node("planning").orElseThrow().maxAttempts = 2;
        h.planningSleepMillis = 3000;
        Orchestrator o = h.create("timeout", "scripted");
        assertThat(o.run()).isEqualTo(RunStatus.SAFE_STOPPED);
        assertThat(o.state().node("planning").attempts).isEqualTo(2);
        assertThat(o.state().node("planning").lastFailureClass).isEqualTo("TIMEOUT");
    }

    @Test
    void aHungBuildCannotFreezeTheCoordinator() {
        long saved = Orchestrator.lockWaitSeconds;
        Orchestrator.lockWaitSeconds = 1;
        try {
            h.graph.node("build_and_test").orElseThrow().timeoutSeconds = 1;
            // Far longer than the timeout plus the lock wait, so the only way run() can return while
            // the build is still hanging is that the coordinator gave up on it. No wall-clock bound
            // on the whole run: the earlier nodes' git work takes very different times per OS.
            h.build.hangMillis = 60_000;
            Orchestrator o = h.create("hung", "scripted");
            assertThat(o.run()).isEqualTo(RunStatus.SAFE_STOPPED);
            assertThat(h.build.hanging).as("run() returned while the build was still hung").isTrue();
            assertThat(o.state().stopReason).contains("did not release the workspace");
        } finally {
            h.build.releaseHang = true;
            Orchestrator.lockWaitSeconds = saved;
        }
    }
}
