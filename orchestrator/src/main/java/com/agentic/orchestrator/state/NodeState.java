package com.agentic.orchestrator.state;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The execution record for one node: everything the brief asks to track per task (agent,
 * dependencies, status, input/output references, retries, approval status, decisions,
 * failures, timestamps).
 */
public class NodeState {

    public String id;
    public String taskId;
    public String agent;
    public List<String> dependsOn = new ArrayList<>();
    public NodeStatus status = NodeStatus.PENDING;
    public int attempts;
    public int retryCount;
    public int llmCalls;
    /** Artifact name to hash, as read by the last successful execution. */
    public Map<String, String> inputRefs = new LinkedHashMap<>();
    /** Artifact refs written by the last successful execution. */
    public List<String> outputRefs = new ArrayList<>();
    public String approvalStatus = "NOT_REQUIRED";
    public String approvalId;
    /** Git commit holding this node's applied edits, so rollback can revert exactly them. */
    public String appliedCommit;
    public List<String> changedFiles = new ArrayList<>();
    public String feedback;
    public String lastFailureClass;
    public String lastFailure;
    public List<String> decisions = new ArrayList<>();
    public boolean degraded;
    public Instant firstStartedAt;
    public Instant startedAt;
    public Instant finishedAt;
}
