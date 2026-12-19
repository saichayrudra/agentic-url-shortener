package com.agentic.orchestrator.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentic.orchestrator.audit.AuditEvent;
import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MetricsCalculatorTest {

    private final List<AuditEvent> events = new ArrayList<>();
    private final Instant t0 = Instant.parse("2026-01-01T00:00:00Z");

    private void ev(long sec, String type, String node, ObjectNode data) {
        events.add(new AuditEvent(events.size() + 1, t0.plusSeconds(sec), "r", "w", 1, type, node, null, "a",
                data == null ? Json.object() : data, "p", "h"));
    }

    @Test
    void computesRatesMttrAndLatencyFromEvents() {
        ev(0, "run_started", null, null);
        ev(1, "node_started", "a", Json.object().put("reason", "first"));
        ev(2, "node_succeeded", "a", null);
        ev(3, "node_started", "build", Json.object().put("reason", "first"));
        ev(10, "node_failed", "build", Json.object().put("class", "TEST_FAILURE"));
        ev(11, "rollback", "code", null);
        ev(11, "node_started", "code", Json.object().put("reason", "route_back"));
        ev(15, "node_succeeded", "code", null);
        ev(16, "node_started", "build", Json.object().put("reason", "rerun"));
        ev(30, "node_succeeded", "build", null);
        ev(31, "approval_requested", "release", Json.object().put("approvalId", "APR-1").put("kind", "RELEASE"));
        ev(91, "approval_decided", "release", Json.object().put("approvalId", "APR-1"));
        ev(92, "llm_call", "a", Json.object().put("inputTokens", 100).put("outputTokens", 40));
        ev(100, "run_completed", null, null);

        RunMetrics m = MetricsCalculator.calculate(events, true);
        assertThat(m.outcome()).isEqualTo("COMPLETED");
        assertThat(m.nodeExecutions()).isEqualTo(4);
        assertThat(m.nodeSuccesses()).isEqualTo(3);
        assertThat(m.nodeFailures()).isEqualTo(1);
        assertThat(m.successRate()).isEqualTo(0.75);
        assertThat(m.routeBacks()).isEqualTo(1);
        assertThat(m.retryRate()).isEqualTo(0.25);
        assertThat(m.rollbacks()).isEqualTo(1);
        assertThat(m.incidents()).isEqualTo(1);
        assertThat(m.mttrMillis()).isEqualTo(20_000L); // failed at 10s, build green again at 30s
        assertThat(m.endToEndLatencyMillis()).isEqualTo(100_000L);
        assertThat(m.humanWaitMillis()).isEqualTo(60_000L);
        assertThat(m.activeLatencyMillis()).isEqualTo(40_000L);
        assertThat(m.inputTokens()).isEqualTo(100);
    }

    @Test
    void humanLoopsAreNotIncidentsAndUnrecoveredFailuresHaveNoMttr() {
        ev(0, "run_started", null, null);
        ev(1, "node_failed", "req", Json.object().put("class", "CLARIFICATION_NEEDED"));
        ev(2, "node_failed", "build", Json.object().put("class", "TEST_FAILURE"));
        ev(3, "safe_stop", null, null);
        RunMetrics m = MetricsCalculator.calculate(events, true);
        assertThat(m.outcome()).isEqualTo("SAFE_STOPPED");
        assertThat(m.incidents()).isEqualTo(1);
        assertThat(m.recoveredIncidents()).isZero();
        assertThat(m.mttrMillis()).isNull();
    }
}
