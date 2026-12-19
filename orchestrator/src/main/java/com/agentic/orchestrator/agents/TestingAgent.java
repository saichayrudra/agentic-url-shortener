package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Responsibility: turn acceptance criteria into tests, independently of the implementation
 * (it runs in parallel with code generation). Output: test edits and a test_plan mapping each
 * criterion to test ids. Boundary: src/test/** only; may not delete, disable or weaken tests.
 */
public class TestingAgent extends LlmAgent {

    @Override
    public String name() {
        return "testing";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        JsonNode requirements = ctx.artifacts().require("requirements");
        JsonNode design = ctx.artifacts().require("design");
        JsonNode index = ctx.artifacts().require("codebase_index");
        StringBuilder existing = new StringBuilder();
        for (JsonNode t : index.path("testClasses")) {
            existing.append("- ").append(t.path("file").asText()).append(" (").append(t.path("testMethods").asInt())
                    .append(" tests)\n");
        }
        String prompt = section("Requirements", requirements) + section("Design", design)
                + "## Existing test classes\n" + existing;
        JsonNode answer = ask(ctx, prompt, 16000);
        require(answer, "edits", "mappings");
        ObjectNode testPlan = Json.object();
        testPlan.set("mappings", answer.path("mappings"));
        testPlan.put("strategy", answer.path("strategy").asText(""));
        AgentResult result = new AgentResult().artifact("test_plan", testPlan);
        result.edits.addAll(edits(answer));
        addDecisions(result, answer);
        result.summary = answer.path("mappings").size() + " criteria mapped to tests";
        return result;
    }
}
