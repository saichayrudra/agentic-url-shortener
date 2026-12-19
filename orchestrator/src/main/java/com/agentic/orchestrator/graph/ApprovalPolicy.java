package com.agentic.orchestrator.graph;

/** When a node's output must be approved by a human before it takes effect. */
public enum ApprovalPolicy {
    /** Never: the node's gates are the only control. */
    NONE,
    /** Only when the policy engine (or the design itself) classifies the change as HIGH risk. */
    ON_HIGH_RISK,
    /** Always, e.g. the release decision. */
    ALWAYS
}
