package com.agentic.orchestrator.policy;

public record PolicyFinding(String rule, Severity severity, String path, String message) {
}
