package com.agentic.orchestrator.state;

public enum NodeStatus {
    PENDING, RUNNING, AWAITING_APPROVAL, AWAITING_HUMAN, SUCCEEDED, FAILED, INVALIDATED, SKIPPED;

    public boolean runnable() {
        return this == PENDING || this == INVALIDATED;
    }

    public boolean done() {
        return this == SUCCEEDED || this == SKIPPED;
    }
}
