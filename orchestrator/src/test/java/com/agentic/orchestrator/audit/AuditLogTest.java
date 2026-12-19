package com.agentic.orchestrator.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentic.orchestrator.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AuditLogTest {

    @TempDir
    Path dir;

    private AuditLog log() {
        return new AuditLog(dir, Clock.systemUTC(), "run-1", "wf@v1", () -> 1);
    }

    private void write(int n) {
        AuditLog log = log();
        for (int i = 0; i < n; i++) {
            log.append("node_started", "n" + i, Json.object().put("attempt", 1).put("note", "line " + i));
        }
    }

    @Test
    void intactChainVerifiesAndContinuesAcrossReopen() {
        write(3);
        write(2); // a resumed process continues the same chain
        AuditLog.Verification v = AuditLog.verify(dir.resolve(AuditLog.FILE));
        assertThat(v.valid()).isTrue();
        assertThat(v.events()).isEqualTo(5);
        assertThat(AuditLog.read(dir.resolve(AuditLog.FILE)).getLast().seq()).isEqualTo(5);
    }

    @Test
    void editingAnEventIsDetected() throws Exception {
        write(4);
        Path f = dir.resolve(AuditLog.FILE);
        List<String> lines = new ArrayList<>(Files.readAllLines(f));
        lines.set(1, lines.get(1).replace("line 1", "line X"));
        Files.write(f, lines);
        AuditLog.Verification v = AuditLog.verify(f);
        assertThat(v.valid()).isFalse();
        assertThat(v.brokenAtSeq()).isEqualTo(2);
    }

    @Test
    void deletingOrReorderingEventsIsDetected() throws Exception {
        write(4);
        Path f = dir.resolve(AuditLog.FILE);
        List<String> lines = new ArrayList<>(Files.readAllLines(f));
        lines.remove(2);
        Files.write(f, lines);
        assertThat(AuditLog.verify(f).valid()).isFalse();

        write(0);
        lines = new ArrayList<>(Files.readAllLines(f));
        java.util.Collections.swap(lines, 0, 1);
        Files.write(f, lines);
        assertThat(AuditLog.verify(f).valid()).isFalse();
    }
}
