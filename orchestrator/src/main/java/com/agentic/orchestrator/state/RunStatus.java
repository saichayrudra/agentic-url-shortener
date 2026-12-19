package com.agentic.orchestrator.state;

public enum RunStatus {
    RUNNING, PAUSED, COMPLETED, SAFE_STOPPED, FAILED;

    public boolean terminal() {
        return this == COMPLETED || this == SAFE_STOPPED || this == FAILED;
    }
}
