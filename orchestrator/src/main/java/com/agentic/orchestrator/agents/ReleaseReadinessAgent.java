package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.audit.AuditLog;
import com.agentic.orchestrator.state.ApprovalRecord;
import com.agentic.orchestrator.state.NodeState;
import com.agentic.orchestrator.state.NodeStatus;
import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Responsibility: decide whether the change is ready to release, from recorded facts only.
 * Input: run state, audit log, test_report, review, docs_changes. Output: release_report with a
 * GO / NO_GO recommendation. Boundary: read-only; a human gives the final release approval.
 */
public class ReleaseReadinessAgent implements Agent {

    @Override
    public String name() {
        return "release-readiness";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        ArrayNode checks = Json.array();
        boolean go = true;

        boolean allDone = ctx.run().nodes.values().stream()
                .filter(n -> !n.id.equals(ctx.node().id))
                .allMatch(n -> n.status == NodeStatus.SUCCEEDED || n.status == NodeStatus.SKIPPED);
        go &= check(checks, "all-stages-succeeded", allDone, "every stage before release succeeded");

        JsonNode report = ctx.artifacts().require("test_report");
        boolean testsGreen = report.path("success").asBoolean() && report.path("testsRun").asInt() > 0
                && report.path("failures").asInt() == 0 && report.path("errors").asInt() == 0;
        go &= check(checks, "tests-green", testsGreen,
                report.path("testsRun").asInt() + " tests run, " + report.path("failures").asInt() + " failures");

        String docsCommit = ctx.run().nodes.values().stream().filter(n -> "documentation".equals(n.agent))
                .map(n -> n.appliedCommit).filter(c -> c != null).findFirst().orElse(null);
        String expectedTested = docsCommit == null ? ctx.workspace().head() : ctx.workspace().parentOf(docsCommit);
        boolean testedHeadIsCurrent = report.path("workspaceHead").asText().equals(expectedTested);
        go &= check(checks, "tested-code-is-released-code", testedHeadIsCurrent,
                "only documentation changed after the tested commit");

        JsonNode review = ctx.artifacts().require("review");
        go &= check(checks, "review-approved", "APPROVE".equals(review.path("verdict").asText()),
                "review verdict " + review.path("verdict").asText());

        boolean noPending = ctx.run().approvals.stream()
                .noneMatch(a -> a.status == ApprovalRecord.Status.PENDING && a.kind != ApprovalRecord.Kind.RELEASE);
        go &= check(checks, "no-pending-approvals", noPending, "no approvals waiting");

        boolean approvalsCurrent = true;
        for (NodeState n : ctx.run().nodes.values()) {
            if ("APPROVED".equals(n.approvalStatus) && n.approvalId != null) {
                ApprovalRecord a = ctx.run().approval(n.approvalId);
                approvalsCurrent &= a.status == ApprovalRecord.Status.APPROVED;
            }
            if ("REQUIRED".equals(n.approvalStatus)) {
                approvalsCurrent = false;
            }
        }
        go &= check(checks, "approvals-current", approvalsCurrent,
                "every high-impact change was approved as applied");

        AuditLog.Verification v = AuditLog.verify(ctx.runDir().resolve(AuditLog.FILE));
        go &= check(checks, "audit-chain-valid", v.valid(), v.events() + " events, " + v.reason());

        JsonNode docs = ctx.artifacts().require("docs_changes");
        check(checks, "docs-not-degraded", !docs.path("degraded").asBoolean(),
                docs.path("degraded").asBoolean() ? "docs came from the template fallback (warning)" : "docs written");

        ObjectNode out = Json.object().put("recommendation", go ? "GO" : "NO_GO")
                .put("workspaceHead", ctx.workspace().head())
                .put("diffStat", ctx.workspace().diffStat(ctx.run().baselineCommit, "HEAD"));
        out.set("checks", checks);
        AgentResult r = new AgentResult().artifact("release_report", out);
        r.summary = (go ? "GO" : "NO_GO") + " (" + checks.size() + " checks)";
        return r;
    }

    private static boolean check(ArrayNode checks, String id, boolean ok, String detail) {
        checks.addObject().put("id", id).put("passed", ok).put("detail", detail);
        return ok;
    }
}
