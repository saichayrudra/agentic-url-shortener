package com.agentic.orchestrator.llm;

/**
 * @param callIndex 1-based count of LLM calls this node has made in this run (including
 *     retries and re-plans); it is the replay key, so recordings line up with executions.
 */
public record LlmRequest(String agent, String nodeId, int callIndex, String system, String prompt, int maxTokens) {
}
