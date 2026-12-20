package com.agentic.orchestrator.failure;

import java.util.List;

public record RouteDecision(Action action, List<String> targets, String rule, String reason) {

    public enum Action {
        /** Run the same node again with the failure as feedback. */
        RETRY_SAME,
        /** Roll back the owning upstream node(s) and re-run them, then everything after. */
        ROUTE_BACK,
        /** Run the node's deterministic fallback instead of its agent. */
        FALLBACK,
        /** Ask a human (clarification); the run waits. */
        ESCALATE_HUMAN,
        /** Stop cleanly: roll the workspace back to baseline and keep all evidence. */
        SAFE_STOP
    }

    public static RouteDecision of(Action action, String rule, String reason) {
        return new RouteDecision(action, List.of(), rule, reason);
    }
}
