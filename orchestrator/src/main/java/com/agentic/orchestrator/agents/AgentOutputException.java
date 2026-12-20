package com.agentic.orchestrator.agents;

/** The agent's answer could not be used (bad JSON, missing fields). Retryable with feedback. */
public class AgentOutputException extends RuntimeException {

    public AgentOutputException(String message) {
        super(message);
    }
}
