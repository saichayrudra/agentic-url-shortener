package com.agentic.orchestrator.context;

import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared context between stages. Each put that changes content creates a new version file;
 * putting identical content returns the existing version, which is what lets re-planning keep
 * unaffected downstream work (their input hashes do not change).
 */
public class ArtifactStore {

    private final Path dir;
    private final Clock clock;
    private final Map<String, List<Artifact>> history = new ConcurrentHashMap<>();
    private final Map<String, JsonNode> contentCache = new ConcurrentHashMap<>();

    public ArtifactStore(Path dir, Clock clock) {
        this.dir = dir;
        this.clock = clock;
    }

    public synchronized Artifact put(String name, JsonNode content, String producer) {
        String hash = Json.hash(content);
        Optional<Artifact> latest = latest(name);
        if (latest.isPresent() && latest.get().sha256().equals(hash)) {
            return latest.get();
        }
        int version = latest.map(a -> a.version() + 1).orElse(1);
        String file = "artifacts/" + safe(name) + "/v" + version + ".json";
        Json.writePretty(dir.resolve(file), content);
        Artifact artifact = new Artifact(name, version, hash, producer, file, clock.instant());
        history.computeIfAbsent(name, k -> new ArrayList<>()).add(artifact);
        contentCache.put(file, content);
        return artifact;
    }

    public Optional<Artifact> latest(String name) {
        List<Artifact> versions = history.get(name);
        return versions == null || versions.isEmpty() ? Optional.empty() : Optional.of(versions.getLast());
    }

    public Optional<JsonNode> content(String name) {
        return latest(name).map(this::content);
    }

    public JsonNode content(Artifact artifact) {
        return contentCache.computeIfAbsent(artifact.file(), f -> {
            try {
                return Json.MAPPER.readTree(Files.readString(dir.resolve(f)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    public JsonNode require(String name) {
        return content(name).orElseThrow(() -> new IllegalStateException("artifact '" + name + "' is missing"));
    }

    public Optional<String> hash(String name) {
        return latest(name).map(Artifact::sha256);
    }

    /** Current hashes of every artifact whose name matches (a trailing '*' is a prefix wildcard). */
    public Map<String, String> hashes(List<String> names) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String name : names) {
            if (name.endsWith("*")) {
                String prefix = name.substring(0, name.length() - 1);
                history.keySet().stream().filter(k -> k.startsWith(prefix)).sorted()
                        .forEach(k -> hash(k).ifPresent(h -> out.put(k, h)));
            } else {
                hash(name).ifPresent(h -> out.put(name, h));
            }
        }
        return out;
    }

    public Map<String, Artifact> latestAll() {
        Map<String, Artifact> out = new LinkedHashMap<>();
        history.keySet().stream().sorted().forEach(k -> latest(k).ifPresent(a -> out.put(k, a)));
        return out;
    }

    public List<Artifact> all() {
        List<Artifact> out = new ArrayList<>();
        history.values().forEach(out::addAll);
        return out;
    }

    /** Restores the index from the state file when a paused run resumes. */
    public void restore(List<Artifact> artifacts) {
        history.clear();
        for (Artifact a : artifacts) {
            history.computeIfAbsent(a.name(), k -> new ArrayList<>()).add(a);
        }
        history.values().forEach(l -> l.sort((x, y) -> Integer.compare(x.version(), y.version())));
    }

    public boolean remove(String name) {
        return history.remove(name) != null;
    }

    static String safe(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
