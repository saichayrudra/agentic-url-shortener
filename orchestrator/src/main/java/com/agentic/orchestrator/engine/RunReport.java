package com.agentic.orchestrator.engine;

import com.agentic.orchestrator.context.ArtifactStore;
import com.agentic.orchestrator.metrics.RunMetrics;
import com.agentic.orchestrator.state.ApprovalRecord;
import com.agentic.orchestrator.state.NodeState;
import com.agentic.orchestrator.state.RunState;
import com.fasterxml.jackson.databind.JsonNode;

/** Human-readable summary of a run, generated from the state file and the audit-derived metrics. */
public final class RunReport {

    private RunReport() {
    }

    public static String render(RunState s, RunMetrics m, ArtifactStore store) {
        StringBuilder md = new StringBuilder();
        md.append("# Run ").append(s.runId).append("\n\n");
        md.append("| Field | Value |\n|---|---|\n");
        row(md, "Scenario", s.scenarioId);
        row(md, "Workflow", s.workflowId);
        row(md, "Outcome", s.status + (s.stopReason != null ? " (" + s.stopReason + ")" : ""));
        row(md, "Agent mode", s.mode + (s.fault != null ? ", fault overlay `" + s.fault + "`" : ""));
        row(md, "Human decisions", s.decisionsMode);
        row(md, "Requirement version", String.valueOf(s.requirementVersion));
        row(md, "Release tag", s.releaseTag == null ? "none" : "`" + s.releaseTag + "`");
        row(md, "Audit chain", m.auditChainValid() ? "valid" : "BROKEN");
        md.append("\n## Metrics (computed from audit.jsonl)\n\n| Metric | Value |\n|---|---|\n");
        row(md, "Node executions", String.valueOf(m.nodeExecutions()));
        row(md, "Success rate", pct(m.successRate()));
        row(md, "Retry rate", pct(m.retryRate()) + " (" + m.retries() + " retries, " + m.routeBacks() + " route-backs)");
        row(md, "Rollback rate", pct(m.rollbackRate()) + " (" + m.rollbacks() + " rollbacks)");
        row(md, "Re-planned nodes", String.valueOf(m.replans()));
        row(md, "Incidents / recovered", m.incidents() + " / " + m.recoveredIncidents());
        row(md, "MTTR", m.mttrMillis() == null ? "n/a (nothing to recover)" : m.mttrMillis() + " ms");
        row(md, "End-to-end latency", m.endToEndLatencyMillis() + " ms (" + m.activeLatencyMillis()
                + " ms excluding " + m.humanWaitMillis() + " ms of human wait)");
        row(md, "Approvals requested / stale", m.approvalsRequested() + " / " + m.approvalsStale());
        row(md, "LLM calls", m.llmCalls() + " (" + m.inputTokens() + " in, " + m.outputTokens() + " out tokens)");

        md.append("\n## Execution record\n\n");
        md.append("| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (NodeState n : s.nodes.values()) {
            md.append("| ").append(n.id).append(" | ").append(n.taskId == null ? "" : n.taskId).append(" | ")
                    .append(n.agent).append(n.degraded ? " (fallback)" : "").append(" | ").append(n.status)
                    .append(" | ").append(n.attempts).append(" | ").append(n.retryCount).append(" | ")
                    .append(n.approvalStatus).append(n.approvalId != null ? " " + n.approvalId : "").append(" | ")
                    .append(String.join(", ", n.dependsOn)).append(" | ")
                    .append(String.join(", ", n.outputRefs)).append(" | ")
                    .append(n.lastFailureClass == null ? "" : n.lastFailureClass).append(" |\n");
        }
        if (!s.approvals.isEmpty()) {
            md.append("\n## Human checkpoints\n\n| Id | Node | Kind | Status | Risk | By | Comment |\n|---|---|---|---|---|---|---|\n");
            for (ApprovalRecord a : s.approvals) {
                md.append("| ").append(a.id).append(" | ").append(a.nodeId).append(" | ").append(a.kind).append(" | ")
                        .append(a.status).append(" | ").append(a.riskLevel == null ? "" : a.riskLevel).append(" | ")
                        .append(a.decidedBy == null ? "" : a.decidedBy).append(" | ")
                        .append(a.comment == null ? (a.answers == null ? "" : a.answers.toString()) : a.comment)
                        .append(" |\n");
            }
        }
        if (!m.incidentLog().isEmpty()) {
            md.append("\n## Incidents\n\n| Node | Failure | Opened | Recovered | Time to recover |\n|---|---|---|---|---|\n");
            for (RunMetrics.Incident i : m.incidentLog()) {
                md.append("| ").append(i.nodeId()).append(" | ").append(i.failureClass()).append(" | ")
                        .append(i.openedAt()).append(" | ").append(i.recoveredAt() == null ? "not recovered" : i.recoveredAt())
                        .append(" | ").append(i.millis() == null ? "" : i.millis() + " ms").append(" |\n");
            }
        }
        store.content("release_report").ifPresent(r -> {
            md.append("\n## Release readiness: ").append(r.path("recommendation").asText()).append("\n\n");
            for (JsonNode c : r.path("checks")) {
                md.append("- ").append(c.path("passed").asBoolean() ? "[x] " : "[ ] ").append(c.path("id").asText())
                        .append(": ").append(c.path("detail").asText()).append('\n');
            }
        });
        md.append("\nFiles: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, ")
                .append("`artifacts/` (every versioned artifact), `release.patch` (when released).\n");
        return md.toString();
    }

    private static void row(StringBuilder md, String k, String v) {
        md.append("| ").append(k).append(" | ").append(v).append(" |\n");
    }

    private static String pct(double v) {
        return Math.round(v * 1000) / 10.0 + "%";
    }
}
