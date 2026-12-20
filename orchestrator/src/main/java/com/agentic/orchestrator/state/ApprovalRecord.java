package com.agentic.orchestrator.state;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A human checkpoint. Approvals are bound to the hashes of exactly what was shown to the
 * approver; if that content changes, the approval becomes STALE and must be given again.
 */
public class ApprovalRecord {

    public enum Kind { CHANGE_APPROVAL, RELEASE, CLARIFICATION }

    public enum Status { PENDING, APPROVED, REJECTED, ANSWERED, STALE }

    public String id;
    public String nodeId;
    public Kind kind;
    public Status status = Status.PENDING;
    public String reason;
    public String riskLevel;
    public Map<String, String> boundHashes = new LinkedHashMap<>();
    public List<String> questions;
    public Map<String, String> answers;
    public String decidedBy;
    public String comment;
    public String source;
    public Instant requestedAt;
    public Instant decidedAt;
}
