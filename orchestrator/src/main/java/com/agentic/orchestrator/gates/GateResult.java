package com.agentic.orchestrator.gates;

import com.agentic.orchestrator.failure.Failure;
import com.agentic.orchestrator.failure.FailureClass;

public record GateResult(String gate, boolean passed, String message, Failure failure) {

    public static GateResult pass(String gate, String message) {
        return new GateResult(gate, true, message, null);
    }

    public static GateResult fail(String gate, Failure failure) {
        return new GateResult(gate, false, failure.message(), failure);
    }

    public static GateResult fail(String gate, String message) {
        return fail(gate, Failure.of(FailureClass.GATE_FAILED, gate + ": " + message));
    }
}
