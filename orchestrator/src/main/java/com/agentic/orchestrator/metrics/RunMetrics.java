package com.agentic.orchestrator.metrics;

import java.util.List;
import java.util.Map;

/** Reliability metrics for one run, every number derived from the audit log. */
public record RunMetrics(
        String runId,
        String outcome,
        boolean auditChainValid,
        int nodeExecutions,
        int nodeSuccesses,
        int nodeFailures,
        double successRate,
        int retries,
        int routeBacks,
        double retryRate,
        int rollbacks,
        double rollbackRate,
        int replans,
        int fallbacks,
        int incidents,
        int recoveredIncidents,
        Long mttrMillis,
        List<Incident> incidentLog,
        long endToEndLatencyMillis,
        long humanWaitMillis,
        long activeLatencyMillis,
        int approvalsRequested,
        int approvalsStale,
        int clarifications,
        int llmCalls,
        long inputTokens,
        long outputTokens,
        Map<String, Integer> executionsByAgent) {

    public record Incident(String nodeId, String failureClass, String openedAt, String recoveredAt, Long millis) {
    }
}
