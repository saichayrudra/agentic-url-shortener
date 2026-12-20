package com.agentic.orchestrator.llm;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * One recorded LLM exchange. {@code provenance} says honestly where it came from:
 * "recorded-live" (captured from the API by record mode) or "authored-offline" (written by
 * hand for the offline demo; such files carry no prompt hash).
 */
public class Cassette {
    public String key;
    public String agent;
    public String provenance;
    public String model;
    public String promptSha256;
    public String note;
    /** The model's answer. Usually a JSON object; stored as JSON so recordings stay reviewable. */
    public JsonNode response;
    public long inputTokens;
    public long outputTokens;
    public long latencyMillis;
}
