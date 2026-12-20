package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.graph.Impact;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What an agent proposes. Nothing here has taken effect yet; the engine decides that. */
public class AgentResult {

    public Map<String, JsonNode> artifacts = new LinkedHashMap<>();
    public List<FileEdit> edits = new ArrayList<>();
    public List<Decision> decisions = new ArrayList<>();
    /** Risk the agent itself declares (e.g. the design's risk level); the policy engine may raise it. */
    public Impact declaredRisk = Impact.LOW;
    public boolean degraded;
    public String summary;

    public record Decision(String decision, String rationale, List<String> alternatives) {
    }

    public AgentResult artifact(String name, JsonNode content) {
        artifacts.put(name, content);
        return this;
    }

    public AgentResult decision(String decision, String rationale) {
        decisions.add(new Decision(decision, rationale, List.of()));
        return this;
    }
}
