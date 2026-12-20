package com.agentic.orchestrator.llm;

public record LlmResponse(
        String text,
        String model,
        String source,
        String provenance,
        String promptSha256,
        /** "matched" (replay, hash equal), "unverified" (replay of an authored recording without a hash), or "live". */
        String promptCheck,
        long inputTokens,
        long outputTokens,
        long latencyMillis) {
}
