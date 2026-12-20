package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Deterministic fallback for documentation: a change note built from the spec and design. */
public class DocsTemplateAgent implements Agent {

    @Override
    public String name() {
        return "docs-template";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        JsonNode req = ctx.artifacts().require("requirements");
        JsonNode design = ctx.artifacts().require("design");
        StringBuilder md = new StringBuilder("# ").append(req.path("title").asText()).append("\n\n")
                .append("_Generated from the template fallback because the documentation agent failed._\n\n")
                .append(req.path("summary").asText()).append("\n\n## Acceptance criteria\n\n");
        req.path("acceptanceCriteria").forEach(ac -> md.append("- **").append(ac.path("id").asText()).append("** ")
                .append(ac.path("text").asText()).append('\n'));
        md.append("\n## Design\n\n").append(design.path("summary").asText()).append('\n');
        String path = "docs/changes/" + ctx.run().runId + ".md";
        AgentResult result = new AgentResult();
        result.edits.add(FileEdit.create(path, md.toString()));
        ObjectNode docs = Json.object().put("summary", "template change note").put("degraded", true);
        docs.putArray("files").add(path);
        result.artifact("docs_changes", docs);
        result.degraded = true;
        result.summary = "degraded: wrote " + path;
        return result;
    }
}
