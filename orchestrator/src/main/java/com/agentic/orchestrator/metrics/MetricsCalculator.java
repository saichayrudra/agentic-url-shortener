package com.agentic.orchestrator.metrics;

import com.agentic.orchestrator.audit.AuditEvent;
import com.agentic.orchestrator.audit.AuditLog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Derives metrics from audit events only, never from in-memory counters, so anyone can
 * recompute them from the committed audit.jsonl and get the same numbers.
 *
 * <ul>
 *   <li>successRate = node_succeeded / node_started (attempt level)</li>
 *   <li>retryRate = (retries + route-backs) / node_started</li>
 *   <li>rollbackRate = rollback events / node_started</li>
 *   <li>MTTR = mean time from an automated failure of a node to that node's next success.
 *       Human loops (clarifications, rejected approvals) are not failures to repair and are excluded.</li>
 *   <li>end-to-end latency = first run_started to the terminal event; active latency subtracts
 *       time spent waiting on humans.</li>
 * </ul>
 */
public final class MetricsCalculator {

    private static final Set<String> HUMAN_LOOP_FAILURES = Set.of("CLARIFICATION_NEEDED", "APPROVAL_REJECTED");

    private MetricsCalculator() {
    }

    public static RunMetrics fromRunDir(Path runDir) {
        Path file = runDir.resolve(AuditLog.FILE);
        return calculate(AuditLog.read(file), AuditLog.verify(file).valid());
    }

    public static RunMetrics calculate(List<AuditEvent> events, boolean chainValid) {
        int started = 0;
        int succeeded = 0;
        int failed = 0;
        int retries = 0;
        int routeBacks = 0;
        int rollbacks = 0;
        int replans = 0;
        int fallbacks = 0;
        int approvals = 0;
        int stale = 0;
        int clarifications = 0;
        int llmCalls = 0;
        long inTokens = 0;
        long outTokens = 0;
        long humanWait = 0;
        Long runStart = null;
        Long runEnd = null;
        String outcome = "RUNNING";
        String runId = events.isEmpty() ? null : events.getFirst().runId();
        Map<String, Integer> byAgent = new TreeMap<>();
        Map<String, AuditEvent> openIncidents = new HashMap<>();
        List<RunMetrics.Incident> incidents = new ArrayList<>();
        Map<String, Long> waitingSince = new LinkedHashMap<>();

        for (AuditEvent e : events) {
            switch (e.type()) {
                case "run_started" -> {
                    if (runStart == null) {
                        runStart = e.epochMillis();
                    }
                }
                case "node_started" -> {
                    started++;
                    if (e.agent() != null) {
                        byAgent.merge(e.agent(), 1, Integer::sum);
                    }
                    String reason = text(e, "reason");
                    if ("retry".equals(reason)) {
                        retries++;
                    } else if ("route_back".equals(reason)) {
                        routeBacks++;
                    } else if ("fallback".equals(reason)) {
                        fallbacks++;
                    }
                }
                case "node_succeeded" -> {
                    succeeded++;
                    AuditEvent open = openIncidents.remove(e.nodeId());
                    if (open != null) {
                        incidents.add(new RunMetrics.Incident(e.nodeId(), text(open, "class"), open.ts().toString(),
                                e.ts().toString(), e.epochMillis() - open.epochMillis()));
                    }
                }
                case "node_failed" -> {
                    failed++;
                    String cls = text(e, "class");
                    if (!HUMAN_LOOP_FAILURES.contains(cls)) {
                        openIncidents.putIfAbsent(e.nodeId(), e);
                    }
                }
                case "rollback" -> rollbacks++;
                case "node_invalidated" -> replans++;
                case "approval_requested" -> {
                    approvals++;
                    if ("CLARIFICATION".equals(text(e, "kind"))) {
                        clarifications++;
                    }
                    waitingSince.put(text(e, "approvalId"), e.epochMillis());
                }
                case "approval_decided", "approval_reused" -> {
                    Long since = waitingSince.remove(text(e, "approvalId"));
                    if (since != null) {
                        humanWait += e.epochMillis() - since;
                    }
                }
                case "approval_stale" -> stale++;
                case "llm_call" -> {
                    llmCalls++;
                    inTokens += e.data().path("inputTokens").asLong();
                    outTokens += e.data().path("outputTokens").asLong();
                }
                case "run_completed" -> {
                    outcome = "COMPLETED";
                    runEnd = e.epochMillis();
                }
                case "safe_stop" -> {
                    outcome = "SAFE_STOPPED";
                    runEnd = e.epochMillis();
                }
                case "run_paused" -> {
                    outcome = "PAUSED";
                    runEnd = e.epochMillis();
                }
                case "run_resumed" -> outcome = "RUNNING";
                default -> {
                    // other events carry lineage, not metrics
                }
            }
        }
        for (AuditEvent open : openIncidents.values()) {
            incidents.add(new RunMetrics.Incident(open.nodeId(), text(open, "class"), open.ts().toString(), null, null));
        }
        List<Long> recovered = incidents.stream().map(RunMetrics.Incident::millis).filter(m -> m != null).toList();
        Long mttr = recovered.isEmpty() ? null
                : Math.round(recovered.stream().mapToLong(Long::longValue).average().orElse(0));
        long e2e = runStart == null || runEnd == null ? 0 : runEnd - runStart;
        return new RunMetrics(runId, outcome, chainValid, started, succeeded, failed,
                ratio(succeeded, started), retries, routeBacks, ratio(retries + routeBacks, started),
                rollbacks, ratio(rollbacks, started), replans, fallbacks,
                incidents.size(), recovered.size(), mttr, incidents, e2e, humanWait, Math.max(0, e2e - humanWait),
                approvals, stale, clarifications, llmCalls, inTokens, outTokens, byAgent);
    }

    private static double ratio(int a, int b) {
        return b == 0 ? 0 : Math.round(1000.0 * a / b) / 1000.0;
    }

    private static String text(AuditEvent e, String field) {
        return e.data() == null || e.data().path(field).isMissingNode() ? null : e.data().path(field).asText();
    }
}
