package com.agentic.orchestrator.llm;

public record LlmResponse(
        String text,
        String model,
        String source,
        String provenance,
        String promptSha256,
        boolean promptMatchesRecording,
        long inputTokens,
        long outputTokens,
        long latencyMillis) {
}
