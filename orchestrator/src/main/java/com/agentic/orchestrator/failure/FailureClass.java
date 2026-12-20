package com.agentic.orchestrator.failure;

public enum FailureClass {
    /** The agent's answer was not valid JSON or missed required fields. */
    AGENT_OUTPUT_INVALID,
    /** The agent or its model call failed in a way a retry may fix. */
    AGENT_ERROR,
    /** Replay mode has no recording for this call; a configuration error, never retried. */
    RECORDING_MISSING,
    /** Replay has a recording made for a different prompt (prompts or inputs changed); re-record it. */
    RECORDING_STALE,
    /** Credentials, model or request are wrong (HTTP 4xx); retrying cannot help. */
    LLM_CONFIG,
    TIMEOUT,
    GATE_FAILED,
    PATCH_CONFLICT,
    POLICY_BLOCKED,
    COMPILE_MAIN,
    COMPILE_TEST,
    TEST_FAILURE,
    REVIEW_BLOCKING,
    CLARIFICATION_NEEDED,
    APPROVAL_REJECTED,
    BUDGET_EXHAUSTED
}
