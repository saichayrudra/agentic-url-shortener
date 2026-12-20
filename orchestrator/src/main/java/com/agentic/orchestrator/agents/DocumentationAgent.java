package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Responsibility: update API and usage docs for the change. Input: requirements, design,
 * code_changes. Output: doc edits. Boundary: docs/** and README.md only. Falls back to a
 * deterministic template (marked degraded) when it keeps failing.
 */
public class DocumentationAgent extends LlmAgent {

    @Override
    public String name() {
        return "documentation";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        JsonNode requirements = ctx.artifacts().require("requirements");
        JsonNode design = ctx.artifacts().require("design");
        ArrayNode changes = Json.array();
        ctx.artifacts().latestAll().keySet().stream().filter(k -> k.startsWith("code_changes:"))
                .forEach(k -> changes.add(ctx.artifacts().require(k)));
        String readme = ctx.workspace().exists("README.md") ? ctx.workspace().read("README.md") : "(none)";
        String prompt = section("Requirements", requirements) + section("Design", design)
                + section("Code changes", changes) + "## Current README.md\n```\n" + readme + "\n```\n";
        JsonNode answer = ask(ctx, prompt, 8000);
        require(answer, "edits", "summary");
        AgentResult result = new AgentResult();
        result.edits.addAll(edits(answer));
        ObjectNode docs = Json.object().put("summary", answer.path("summary").asText()).put("degraded", false);
        ArrayNode files = docs.putArray("files");
        result.edits.forEach(e -> files.add(e.path()));
        result.artifact("docs_changes", docs);
        result.summary = answer.path("summary").asText();
        return result;
    }
}
