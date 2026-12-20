package com.agentic.orchestrator.policy;

/** BLOCK stops the change outright; HIGH needs a human; MEDIUM and INFO are recorded. */
public enum Severity {
    INFO, MEDIUM, HIGH, BLOCK
}
