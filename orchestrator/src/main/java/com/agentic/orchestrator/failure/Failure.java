package com.agentic.orchestrator.failure;

import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/**
 * A classified failure. {@code signature} identifies "the same problem" across attempts, which
 * is how the router detects that rework is not converging. {@code ownerHints} are file paths,
 * test ids or acceptance criteria that point at the node that should fix it.
 */
public record Failure(FailureClass failureClass, String message, String signature, List<String> ownerHints,
        JsonNode details) {

    public static Failure of(FailureClass cls, String message) {
        return new Failure(cls, message, cls + ":" + message, List.of(), Json.object());
    }

    public static Failure of(FailureClass cls, String message, String signature, List<String> ownerHints) {
        return new Failure(cls, message, cls + ":" + signature, ownerHints, Json.object());
    }

    public Failure withDetails(JsonNode d) {
        return new Failure(failureClass, message, signature, ownerHints, d);
    }
}
