package com.agentic.orchestrator.llm;

/**
 * A failed model call. {@link Kind} decides routing: only TRANSIENT failures are worth retrying;
 * the others cannot be fixed by asking again and stop the run.
 */
public class LlmException extends RuntimeException {

    public enum Kind {
        /** Rate limits, 5xx, network errors, truncated output: retrying may help. */
        TRANSIENT,
        /** Bad or missing credentials, unknown model, malformed request (4xx): retrying cannot help. */
        CONFIG,
        /** Replay has no recording for this call. */
        RECORDING_MISSING,
        /** Replay has a recording, but it was made for a different prompt. */
        RECORDING_STALE,
        /** The run's LLM call budget is used up. */
        BUDGET
    }

    private final Kind kind;

    public LlmException(String message, Kind kind, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public LlmException(String message, Kind kind) {
        this(message, kind, null);
    }

    public Kind kind() {
        return kind;
    }

    public boolean retryable() {
        return kind == Kind.TRANSIENT;
    }
}
