package com.agentic.orchestrator.engine;

import com.agentic.orchestrator.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A scenario folder: scenario.yaml, the requirement text, scripted human decisions and the
 * agent recordings used in replay mode.
 */
public class Scenario {

    public String id;
    public String title;
    public String type;
    public String description;
    public String requirementFile = "requirement.md";
    public String decisionsFile = "human-decisions.yaml";

    public transient Path dir;

    public static Scenario load(Path dir) {
        Scenario s = Json.readYaml(dir.resolve("scenario.yaml"), Scenario.class);
        s.dir = dir.toAbsolutePath().normalize();
        return s;
    }

    public String requirementText() {
        try {
            return Files.readString(dir.resolve(requirementFile));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Decisions decisions() {
        Path f = dir.resolve(decisionsFile);
        return Files.exists(f) ? Json.readYaml(f, Decisions.class) : new Decisions();
    }

    /** Shown at the start of a run, e.g. to say which recorded answers are injected faults. */
    public String notice;
    /** Fault overlay name to a one-line description of what it injects. */
    public Map<String, String> faults = new java.util.LinkedHashMap<>();

    public String faultDescription(String fault) {
        return faults.getOrDefault(fault, "(no description)");
    }

    /** Where record mode writes and {@code --recording live} replays from: live/cassettes. */
    public Path liveCassetteDir() {
        return dir.resolve("live").resolve("cassettes");
    }

    public void clearLiveRecordings() {
        Path live = liveCassetteDir();
        if (!Files.exists(live)) {
            return;
        }
        try (java.util.stream.Stream<Path> walk = Files.walk(live)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<Path> cassetteDirs(String fault) {
        return cassetteDirs(fault, "authored");
    }

    /** @param recording "authored" (cassettes/, written offline) or "live" (live/cassettes/, recorded from the API) */
    public List<Path> cassetteDirs(String fault, String recording) {
        List<Path> dirs = new ArrayList<>();
        if (fault != null && !fault.isBlank()) {
            Path overlay = dir.resolve("faults").resolve(fault).resolve("cassettes");
            if (!Files.isDirectory(overlay)) {
                throw new IllegalArgumentException("scenario " + id + " has no fault '" + fault + "'");
            }
            dirs.add(overlay);
        }
        switch (recording == null ? "authored" : recording) {
            case "authored" -> dirs.add(dir.resolve("cassettes"));
            case "live" -> {
                if (!Files.isDirectory(liveCassetteDir())) {
                    throw new IllegalArgumentException("scenario " + id + " has no live recording yet; run it with --mode record");
                }
                dirs.add(liveCassetteDir());
            }
            default -> throw new IllegalArgumentException("unknown recording '" + recording + "' (authored or live)");
        }
        return dirs;
    }

    /** Human decisions scripted for unattended demo runs. Recorded in the audit as scripted. */
    public static class Decisions {
        public List<Entry> decisions = new ArrayList<>();
        public List<Amendment> amendments = new ArrayList<>();
    }

    public static class Entry {
        /** Node id; a trailing '*' matches expanded task nodes such as code_generation:T2. */
        public String node;
        /** CHANGE_APPROVAL, RELEASE or CLARIFICATION. */
        public String kind;
        /** APPROVE or REJECT (approvals only). */
        public String decision;
        public String by;
        public String comment;
        public Map<String, String> answers;
        /** Which fault overlay this entry belongs to; empty means the default run. */
        public String fault;

        boolean matches(String nodeId, String k, String activeFault) {
            boolean nodeOk = node.endsWith("*") ? nodeId.startsWith(node.substring(0, node.length() - 1))
                    : node.equals(nodeId);
            boolean faultOk = fault == null ? true : fault.equals(activeFault);
            return nodeOk && kind.equals(k) && faultOk;
        }
    }

    public static class Amendment {
        /** Applied once every node with this id (or its expanded task nodes) has succeeded. */
        public String afterNode;
        public String text;
        public String by;
        public String fault;
    }
}
