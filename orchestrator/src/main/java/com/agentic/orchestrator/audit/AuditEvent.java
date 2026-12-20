package com.agentic.orchestrator.audit;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;

/**
 * One line of the audit log. {@code hash = sha256(prevHash + canonical(event without hash))},
 * so editing, deleting or reordering any line breaks every hash after it.
 */
public record AuditEvent(
        long seq,
        Instant ts,
        String runId,
        String workflowId,
        int requirementVersion,
        String type,
        String nodeId,
        String taskId,
        String agent,
        JsonNode data,
        String prevHash,
        String hash) {

    public AuditEvent withHash(String newHash) {
        return new AuditEvent(seq, ts, runId, workflowId, requirementVersion, type, nodeId, taskId, agent, data,
                prevHash, newHash);
    }

    public long epochMillis() {
        return ts.toEpochMilli();
    }
}
