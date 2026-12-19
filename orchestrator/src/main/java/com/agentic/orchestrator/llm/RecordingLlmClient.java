package com.agentic.orchestrator.llm;

import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;

/** Record mode: calls the live API and saves each exchange as a cassette for later replay. */
public class RecordingLlmClient implements LlmClient {

    private final LlmClient live;
    private final Path cassetteDir;

    public RecordingLlmClient(LlmClient live, Path cassetteDir) {
        this.live = live;
        this.cassetteDir = cassetteDir;
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        LlmResponse response = live.complete(request);
        Cassette c = new Cassette();
        c.key = ReplayLlmClient.key(request.nodeId(), request.callIndex());
        c.agent = request.agent();
        c.provenance = "recorded-live";
        c.model = response.model();
        c.promptSha256 = response.promptSha256();
        c.inputTokens = response.inputTokens();
        c.outputTokens = response.outputTokens();
        c.latencyMillis = response.latencyMillis();
        JsonNode parsed;
        try {
            parsed = Json.extractObject(response.text());
        } catch (IllegalArgumentException e) {
            parsed = Json.MAPPER.getNodeFactory().textNode(response.text());
        }
        c.response = parsed;
        Json.writePretty(cassetteDir.resolve(c.key + ".json"), c);
        return new LlmResponse(response.text(), response.model(), "record", "recorded-live",
                response.promptSha256(), "live", response.inputTokens(), response.outputTokens(),
                response.latencyMillis());
    }

    @Override
    public String mode() {
        return "record";
    }
}
