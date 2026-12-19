package com.agentic.orchestrator.graph;

public enum Impact {
    LOW, MEDIUM, HIGH;

    public boolean atLeast(Impact other) {
        return compareTo(other) >= 0;
    }
}
