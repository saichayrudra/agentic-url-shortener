package com.agentic.orchestrator.graph;

import java.util.ArrayList;
import java.util.List;

/**
 * One node of the SDLC graph, loaded from YAML. A node is either an agent stage or, when
 * {@code expandPerTask} is set, a template the engine expands into one node per planned task.
 */
public class NodeSpec {

    public String id;
    public String agent;
    public String description;
    public List<String> dependsOn = new ArrayList<>();
    public List<String> inputs = new ArrayList<>();
    public List<String> outputs = new ArrayList<>();
    public List<String> entryGates = new ArrayList<>();
    public List<String> exitGates = new ArrayList<>();
    /** Path globs (relative to the workspace) the node's agent may write. Empty means read-only. */
    public List<String> writes = new ArrayList<>();
    public ApprovalPolicy approval = ApprovalPolicy.NONE;
    public Impact impact = Impact.LOW;
    public int maxAttempts = 2;
    public int timeoutSeconds = 300;
    /** Optional deterministic fallback used when the agent keeps failing. */
    public String fallback;
    public boolean expandPerTask;
    /** For expanded task nodes: the task id they implement. */
    public String taskId;

    public NodeSpec copy() {
        NodeSpec c = new NodeSpec();
        c.id = id;
        c.agent = agent;
        c.description = description;
        c.dependsOn = new ArrayList<>(dependsOn);
        c.inputs = new ArrayList<>(inputs);
        c.outputs = new ArrayList<>(outputs);
        c.entryGates = new ArrayList<>(entryGates);
        c.exitGates = new ArrayList<>(exitGates);
        c.writes = new ArrayList<>(writes);
        c.approval = approval;
        c.impact = impact;
        c.maxAttempts = maxAttempts;
        c.timeoutSeconds = timeoutSeconds;
        c.fallback = fallback;
        c.expandPerTask = expandPerTask;
        c.taskId = taskId;
        return c;
    }

    @Override
    public String toString() {
        return id;
    }
}
