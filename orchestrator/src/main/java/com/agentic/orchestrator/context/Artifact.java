package com.agentic.orchestrator.context;

import java.time.Instant;

/** A versioned, content-addressed output of a node. Lineage is the producer plus its input hashes. */
public record Artifact(String name, int version, String sha256, String producer, String file, Instant createdAt) {

    public String ref() {
        return name + "@v" + version + "#" + sha256.substring(0, 12);
    }
}
