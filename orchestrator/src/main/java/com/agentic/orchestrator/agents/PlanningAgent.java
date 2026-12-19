package com.agentic.orchestrator.agents;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Responsibility: decompose the spec into tasks with dependencies and sequencing.
 * Input: requirements, codebase_index. Output: task_plan.
 * Boundary: cannot change stages or gates; the plan is validated as a graph before use.
 */
public class PlanningAgent extends LlmAgent {

    @Override
    public String name() {
        return "planning";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        JsonNode requirements = ctx.artifacts().require("requirements");
        JsonNode index = ctx.artifacts().require("codebase_index");
        String prompt = section("Requirements", requirements)
                + section("Codebase summary", CodebaseScanner.summary(index));
        JsonNode answer = ask(ctx, prompt, 8000);
        require(answer, "tasks", "sequencingRationale");
        for (JsonNode t : answer.path("tasks")) {
            require(t, "id", "title", "acceptanceCriteria", "files");
        }
        JsonNode plan = answer.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) plan).remove("decisions");
        AgentResult result = new AgentResult().artifact("task_plan", plan);
        addDecisions(result, answer);
        result.summary = answer.path("tasks").size() + " tasks";
        return result;
    }
}
