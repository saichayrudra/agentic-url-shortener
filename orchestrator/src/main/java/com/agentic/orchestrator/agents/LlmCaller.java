package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.llm.LlmResponse;

/** Supplied by the engine: counts calls, enforces the run's LLM budget and audits each call. */
@FunctionalInterface
public interface LlmCaller {

    LlmResponse call(String system, String prompt, int maxTokens);
}
