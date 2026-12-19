package com.agentic.orchestrator.llm;

import com.agentic.orchestrator.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Deterministic offline mode: answers come from cassette files keyed by node and call index.
 * Fault overlays are searched first so a scenario can swap in a failing answer.
 */
public class ReplayLlmClient implements LlmClient {

    private final List<Path> cassetteDirs;

    public ReplayLlmClient(List<Path> cassetteDirs) {
        this.cassetteDirs = cassetteDirs;
    }

    public static String key(String nodeId, int callIndex) {
        return nodeId.replaceAll("[^A-Za-z0-9._-]", "_") + "/" + callIndex;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        String key = key(request.nodeId(), request.callIndex());
        for (Path dir : cassetteDirs) {
            Path file = dir.resolve(key + ".json");
            if (Files.exists(file)) {
                Cassette c = Json.read(file, Cassette.class);
                String promptHash = Json.sha256(request.system() + "\n\n" + request.prompt());
                String check;
                if (c.promptSha256 == null) {
                    check = "unverified"; // authored offline: there was no real prompt to hash
                } else if (c.promptSha256.equals(promptHash)) {
                    check = "matched";
                } else {
                    throw new LlmException("recording " + key + " was made for a different prompt (recorded "
                            + c.promptSha256.substring(0, 12) + ", now " + promptHash.substring(0, 12)
                            + "); re-record it with --mode record", LlmException.Kind.RECORDING_STALE);
                }
                String text = c.response.isTextual() ? c.response.asText() : Json.pretty(c.response);
                return new LlmResponse(text, c.model, "replay:" + dir.getFileName() + "/" + key,
                        c.provenance, promptHash, check, c.inputTokens, c.outputTokens, 0);
            }
        }
        throw new LlmException("no recording for " + key + " in " + cassetteDirs
                + " (record it with --mode record, or the agent asked something new)", LlmException.Kind.RECORDING_MISSING);
    }

    @Override
    public String mode() {
        return "replay";
    }
}
