package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/**
 * Responsibility: implement one planned task. Input: only its task slice (plan entry, design
 * entry, owned acceptance criteria, constraints), so unrelated requirement changes keep its work.
 * Output: file edits plus a code_changes record. Boundary: may write only src/main/** (the
 * graph's writes list); migrations and build files trigger human approval via policy.
 */
public class CodeGenerationAgent extends LlmAgent {

    @Override
    public String name() {
        return "code-generation";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        String taskId = ctx.node().taskId;
        JsonNode task = ctx.artifacts().require("task:" + taskId);
        StringBuilder sources = new StringBuilder();
        for (JsonNode f : task.path("design").path("files")) {
            String path = f.path("path").asText();
            if (ctx.workspace().exists(path)) {
                sources.append("### ").append(path).append("\n```\n").append(ctx.workspace().read(path)).append("\n```\n");
            }
        }
        String prompt = section("Task " + taskId + " (plan, design and the acceptance criteria it owns)", task)
                + "## Current content of the files to modify\n" + sources;
        JsonNode answer = ask(ctx, prompt, 16000);
        require(answer, "summary");
        if (!answer.path("edits").isArray()) {
            throw new AgentOutputException("missing required field 'edits' (an array; empty if nothing changes)");
        }
        List<FileEdit> edits = edits(answer);
        if (edits.isEmpty()) {
            // A task may legitimately need no production change (seen live in scenario B: the design
            // put the only file under src/test). That is acceptable only if the design names no
            // src/main file for this task; otherwise an empty answer is a task left undone.
            List<String> mainFiles = new java.util.ArrayList<>();
            task.path("design").path("files").forEach(f -> {
                String path = f.path("path").asText();
                if (path.startsWith("src/main/")) {
                    mainFiles.add(path);
                }
            });
            if (!mainFiles.isEmpty()) {
                throw new AgentOutputException("no edits, but the design changes " + String.join(", ", mainFiles));
            }
        }
        ObjectNode changes = Json.object().put("task", taskId).put("summary", answer.path("summary").asText());
        ArrayNode files = changes.putArray("files");
        edits.forEach(e -> files.addObject().put("path", e.path()).put("op", e.op()));
        changes.put("editsHash", Json.hash(edits));
        AgentResult result = new AgentResult().artifact("code_changes:" + taskId, changes);
        result.edits.addAll(edits);
        addDecisions(result, answer);
        result.summary = answer.path("summary").asText();
        return result;
    }
}
