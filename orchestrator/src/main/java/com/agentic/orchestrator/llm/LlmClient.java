package com.agentic.orchestrator.llm;

public interface LlmClient {

    LlmResponse complete(LlmRequest request);

    /** live, record or replay; shown in the audit log next to every call. */
    String mode();
}
