package com.agentic.orchestrator.state;

import com.agentic.orchestrator.context.Artifact;
import com.agentic.orchestrator.graph.GraphSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Everything needed to resume a run after a pause or a crash. Saved after every transition. */
public class RunState {

    public String runId;
    public String workflowId;
    public String scenarioId;
    public String scenarioDir;
    public String mode;
    public String fault;
    /** Which recordings replay uses: authored (offline) or live (recorded from the API). */
    public String recording;
    public String decisionsMode;
    public int requirementVersion = 1;
    public RunStatus status = RunStatus.RUNNING;
    public String stopReason;
    public String baselineCommit;
    public String releaseTag;
    public Instant createdAt;
    public Instant finishedAt;
    public int totalAttempts;
    public int routeBacks;
    public int llmCalls;
    public int approvalSeq;
    public List<String> appliedAmendments = new ArrayList<>();
    public Map<String, Integer> failureSignatures = new LinkedHashMap<>();
    /** Scripted decisions already consumed, by key, so a resumed run does not reuse them. */
    public Map<String, Integer> consumedDecisions = new LinkedHashMap<>();
    /** The graph actually executing, including expanded task nodes. */
    public GraphSpec graph;
    public Map<String, NodeState> nodes = new LinkedHashMap<>();
    public List<ApprovalRecord> approvals = new ArrayList<>();
    public List<Artifact> artifacts = new ArrayList<>();

    public NodeState node(String id) {
        NodeState n = nodes.get(id);
        if (n == null) {
            throw new IllegalArgumentException("no node '" + id + "'");
        }
        return n;
    }

    public ApprovalRecord approval(String id) {
        return approvals.stream().filter(a -> a.id.equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no approval '" + id + "'"));
    }
}
