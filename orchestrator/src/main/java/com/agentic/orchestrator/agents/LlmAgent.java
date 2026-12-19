package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.llm.LlmResponse;
import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** Shared plumbing for agents backed by a model: prompt loading, JSON extraction, validation. */
abstract class LlmAgent implements Agent {

    private final String system;

    LlmAgent() {
        this.system = Prompts.load(name());
    }

    protected JsonNode ask(AgentContext ctx, String prompt, int maxTokens) {
        StringBuilder full = new StringBuilder(prompt);
        if (ctx.feedback() != null && !ctx.feedback().isBlank()) {
            full.append("\n\n## Feedback from the previous attempt (fix this)\n").append(ctx.feedback());
        }
        LlmResponse response = ctx.llm().call(system, full.toString(), maxTokens);
        try {
            return Json.extractObject(response.text());
        } catch (IllegalArgumentException e) {
            throw new AgentOutputException(name() + " returned unusable output: " + e.getMessage());
        }
    }

    protected static void require(JsonNode node, String... fields) {
        for (String f : fields) {
            JsonNode v = node.path(f);
            if (v.isMissingNode() || v.isNull() || (v.isTextual() && v.asText().isBlank())
                    || (v.isArray() && v.isEmpty())) {
                throw new AgentOutputException("missing required field '" + f + "'");
            }
        }
    }

    protected static List<FileEdit> edits(JsonNode answer) {
        List<FileEdit> out = new ArrayList<>();
        for (JsonNode e : answer.path("edits")) {
            String op = e.path("op").asText("");
            String path = e.path("path").asText("");
            if (path.isBlank() || op.isBlank()) {
                throw new AgentOutputException("every edit needs 'path' and 'op'");
            }
            out.add(new FileEdit(path, op, text(e, "content"), text(e, "find"), text(e, "replace")));
        }
        return out;
    }

    protected static void addDecisions(AgentResult result, JsonNode answer) {
        for (JsonNode d : answer.path("decisions")) {
            List<String> alternatives = new ArrayList<>();
            d.path("alternatives").forEach(a -> alternatives.add(a.asText()));
            result.decisions.add(new AgentResult.Decision(d.path("decision").asText(), d.path("rationale").asText(),
                    alternatives));
        }
    }

    private static String text(JsonNode n, String f) {
        return n.hasNonNull(f) ? n.get(f).asText() : null;
    }

    protected static String section(String title, Object value) {
        String body = value instanceof JsonNode n ? Json.pretty(n) : String.valueOf(value);
        return "## " + title + "\n" + body + "\n\n";
    }
}
