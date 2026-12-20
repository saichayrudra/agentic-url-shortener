package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.graph.Impact;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Responsibility: design the change and assess its impact on modules, APIs and data flows.
 * Input: requirements, task_plan, codebase_index. Output: design (with a risk level).
 * Boundary: writes no code. The impact list the model gives is merged with callers computed
 * from the code itself, and a HIGH risk design needs human approval before code is written.
 */
public class ArchitectureAgent extends LlmAgent {

    @Override
    public String name() {
        return "architecture";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        JsonNode requirements = ctx.artifacts().require("requirements");
        JsonNode plan = ctx.artifacts().require("task_plan");
        JsonNode index = ctx.artifacts().require("codebase_index");
        StringBuilder sources = new StringBuilder();
        for (String path : plannedFiles(plan)) {
            if (ctx.workspace().exists(path)) {
                sources.append("### ").append(path).append("\n```\n").append(ctx.workspace().read(path)).append("\n```\n");
            }
        }
        String prompt = section("Requirements", requirements) + section("Task plan", plan)
                + section("Codebase summary", CodebaseScanner.summary(index))
                + "## Current source of files the plan touches\n" + sources;
        JsonNode answer = ask(ctx, prompt, 12000);
        require(answer, "summary", "riskLevel", "tasks", "risks");
        Impact risk;
        try {
            risk = Impact.valueOf(answer.path("riskLevel").asText());
        } catch (IllegalArgumentException e) {
            throw new AgentOutputException("riskLevel must be LOW, MEDIUM or HIGH");
        }
        ObjectNode design = answer.deepCopy();
        design.remove("decisions");
        List<String> modified = new ArrayList<>();
        for (JsonNode t : answer.path("tasks")) {
            for (JsonNode f : t.path("files")) {
                if ("modify".equals(f.path("change").asText())) {
                    modified.add(f.path("path").asText());
                }
            }
        }
        ObjectNode impact = design.has("impact") && design.get("impact").isObject()
                ? (ObjectNode) design.get("impact") : design.putObject("impact");
        impact.set("computedCallers", CodebaseScanner.callers(index, modified));
        AgentResult result = new AgentResult().artifact("design", design);
        result.declaredRisk = risk;
        addDecisions(result, answer);
        result.summary = "risk " + risk + ", " + answer.path("tasks").size() + " task designs, "
                + impact.path("computedCallers").size() + " computed callers";
        return result;
    }

    static Set<String> plannedFiles(JsonNode plan) {
        Set<String> files = new LinkedHashSet<>();
        for (JsonNode t : plan.path("tasks")) {
            t.path("files").forEach(f -> files.add(f.isTextual() ? f.asText() : f.path("path").asText()));
        }
        return files;
    }
}
