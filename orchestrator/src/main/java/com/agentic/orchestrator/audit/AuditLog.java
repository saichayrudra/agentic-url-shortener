package com.agentic.orchestrator.audit;

import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;

/** Append-only, hash-chained JSONL event log. The single source of truth for metrics. */
public class AuditLog {

    public static final String FILE = "audit.jsonl";
    static final String GENESIS = "0".repeat(64);

    private final Path file;
    private final Clock clock;
    private final String runId;
    private final String workflowId;
    private final IntSupplier requirementVersion;
    private long seq;
    private String lastHash = GENESIS;

    public AuditLog(Path runDir, Clock clock, String runId, String workflowId, IntSupplier requirementVersion) {
        this.file = runDir.resolve(FILE);
        this.clock = clock;
        this.runId = runId;
        this.workflowId = workflowId;
        this.requirementVersion = requirementVersion;
        if (Files.exists(file)) {
            List<AuditEvent> existing = read(file);
            if (!existing.isEmpty()) {
                AuditEvent last = existing.getLast();
                seq = last.seq();
                lastHash = last.hash();
            }
        }
    }

    public AuditEvent append(String type, String nodeId, String taskId, String agent, JsonNode data) {
        synchronized (this) {
            AuditEvent unsigned = new AuditEvent(seq + 1, clock.instant(), runId, workflowId,
                    requirementVersion.getAsInt(), type, nodeId, taskId, agent,
                    data == null ? Json.object() : data, lastHash, null);
            String hash = hashOf(unsigned);
            AuditEvent event = unsigned.withHash(hash);
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, Json.canonical(event) + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot append audit event", e);
            }
            seq = event.seq();
            lastHash = hash;
            return event;
        }
    }

    public AuditEvent append(String type, String nodeId, JsonNode data) {
        return append(type, nodeId, null, null, data);
    }

    public AuditEvent append(String type, ObjectNode data) {
        return append(type, null, null, null, data);
    }

    public Path file() {
        return file;
    }

    static String hashOf(AuditEvent unsigned) {
        return Json.sha256(unsigned.prevHash() + Json.canonical(unsigned.withHash(null)));
    }

    public static List<AuditEvent> read(Path file) {
        List<AuditEvent> events = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    events.add(Json.MAPPER.readValue(line, AuditEvent.class));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read audit log " + file, e);
        }
        return events;
    }

    public record Verification(boolean valid, long events, Long brokenAtSeq, String reason) {
    }

    /** Recomputes the chain. Any edited, removed, inserted or reordered line is reported. */
    public static Verification verify(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8).stream().filter(l -> !l.isBlank()).toList();
        } catch (IOException e) {
            return new Verification(false, 0, null, "cannot read: " + e.getMessage());
        }
        String prev = GENESIS;
        long expectedSeq = 1;
        for (String line : lines) {
            AuditEvent e;
            try {
                e = Json.MAPPER.readValue(line, AuditEvent.class);
            } catch (IOException ex) {
                return new Verification(false, lines.size(), expectedSeq, "unparseable line");
            }
            if (e.seq() != expectedSeq) {
                return new Verification(false, lines.size(), e.seq(), "sequence gap, expected " + expectedSeq);
            }
            if (!prev.equals(e.prevHash())) {
                return new Verification(false, lines.size(), e.seq(), "prevHash does not match previous event");
            }
            if (!hashOf(e.withHash(null)).equals(e.hash())) {
                return new Verification(false, lines.size(), e.seq(), "event content does not match its hash");
            }
            prev = e.hash();
            expectedSeq++;
        }
        return new Verification(true, lines.size(), null, "chain intact");
    }
}
