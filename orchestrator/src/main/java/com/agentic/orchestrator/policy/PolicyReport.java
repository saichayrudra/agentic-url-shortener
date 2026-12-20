package com.agentic.orchestrator.policy;

import com.agentic.orchestrator.graph.Impact;
import java.util.List;

public record PolicyReport(List<PolicyFinding> findings, Impact risk) {

    public boolean blocked() {
        return findings.stream().anyMatch(f -> f.severity() == Severity.BLOCK);
    }

    public List<PolicyFinding> blocking() {
        return findings.stream().filter(f -> f.severity() == Severity.BLOCK).toList();
    }

    /** Stable identity of what was blocked, used to detect an agent repeating the same violation. */
    public String signature() {
        return blocking().stream().map(f -> f.rule() + "@" + f.path()).sorted().toList().toString();
    }
}
