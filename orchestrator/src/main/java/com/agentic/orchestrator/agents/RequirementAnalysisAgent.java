package com.agentic.orchestrator.agents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.HashSet;
import java.util.Set;

/**
 * Responsibility: interpret intent, surface ambiguity, normalize into a testable spec.
 * Input: requirement_source (text, clarifications, amendments). Output: requirements.
 * Boundary: writes no files; blocking open questions stop the graph until a human answers.
 */
public class RequirementAnalysisAgent extends LlmAgent {

    @Override
    public String name() {
        return "requirement-analysis";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        JsonNode source = ctx.artifacts().require("requirement_source");
        JsonNode answer = ask(ctx, section("Requirement (version " + source.path("version").asInt() + ")", source),
                8000);
        require(answer, "title", "summary", "changeType", "acceptanceCriteria");
        Set<String> ids = new HashSet<>();
        for (JsonNode ac : answer.path("acceptanceCriteria")) {
            String id = ac.path("id").asText("");
            if (!id.matches("AC\\d+") || ac.path("text").asText("").isBlank() || !ids.add(id)) {
                throw new AgentOutputException("each acceptance criterion needs a unique id ACn and text");
            }
        }
        ObjectNode requirements = answer.deepCopy();
        requirements.remove("decisions");
        requirements.put("requirementVersion", source.path("version").asInt());
        if (!requirements.has("openQuestions")) {
            requirements.putArray("openQuestions");
        }
        AgentResult result = new AgentResult().artifact("requirements", requirements);
        addDecisions(result, answer);
        result.summary = answer.path("acceptanceCriteria").size() + " acceptance criteria, "
                + answer.path("openQuestions").size() + " open questions";
        return result;
    }
}
