package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.policy.PolicyEngine;
import com.agentic.orchestrator.policy.PolicyFinding;
import com.agentic.orchestrator.policy.PolicyReport;
import com.agentic.orchestrator.policy.Severity;
import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Responsibility: review the whole change against the spec and policy before release.
 * Input: the workspace diff since baseline, test_report, test_plan, task_plan.
 * Output: review (verdict and findings). Boundary: read-only; blocking findings route the
 * work back to the code task that owns it.
 *
 * <p>This reviewer is rule-based on purpose: its checks are reproducible, and it re-verifies
 * facts (tests actually passed, criteria actually covered) instead of trusting other agents.
 */
public class CodeReviewAgent implements Agent {

    private final PolicyEngine policy = new PolicyEngine();

    @Override
    public String name() {
        return "code-review";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        JsonNode report = ctx.artifacts().require("test_report");
        JsonNode testPlan = ctx.artifacts().require("test_plan");
        JsonNode requirements = ctx.artifacts().require("requirements");
        String baseline = ctx.run().baselineCommit;
        String head = ctx.workspace().head();
        List<String> changed = List.of(ctx.workspace().diffNames(baseline, head).split("\\R")).stream()
                .filter(s -> !s.isBlank()).toList();

        ArrayNode findings = Json.array();
        // 1. Policy over the final content of every changed file (catches anything assembled across tasks).
        List<FileEdit> finalContent = new ArrayList<>();
        for (String path : changed) {
            if (ctx.workspace().exists(path)) {
                finalContent.add(FileEdit.create(path, ctx.workspace().read(path)));
            }
        }
        PolicyReport pr = policy.evaluate(List.of("**"), finalContent, null);
        for (PolicyFinding f : pr.findings()) {
            if (f.severity() == Severity.BLOCK) {
                finding(findings, "blocking", "policy:" + f.rule(), f.path(), f.message());
            }
        }
        // 2. Every acceptance criterion has at least one mapped test that actually passed.
        Set<String> passed = new HashSet<>();
        report.path("tests").forEach(t -> {
            if ("passed".equals(t.path("status").asText())) {
                passed.add(t.path("id").asText());
            }
        });
        for (JsonNode ac : requirements.path("acceptanceCriteria")) {
            String id = ac.path("id").asText();
            boolean covered = false;
            for (JsonNode m : testPlan.path("mappings")) {
                if (id.equals(m.path("ac").asText())) {
                    for (JsonNode t : m.path("tests")) {
                        covered |= passed.contains(t.asText());
                    }
                }
            }
            if (!covered) {
                finding(findings, "blocking", "coverage", id, "no passing test covers " + id);
            }
        }
        // 3. Hygiene in production code.
        boolean testsChanged = changed.stream().anyMatch(p -> p.contains("src/test/"));
        boolean mainChanged = changed.stream().anyMatch(p -> p.contains("src/main/java"));
        if (mainChanged && !testsChanged) {
            finding(findings, "major", "tests", "*", "production code changed without test changes");
        }
        for (String path : changed) {
            if (path.contains("src/main/") && ctx.workspace().exists(path)) {
                String src = ctx.workspace().read(path);
                if (src.contains("TODO") || src.contains("FIXME")) {
                    finding(findings, "minor", "todo", path, "TODO/FIXME left in production code");
                }
            }
        }
        long blocking = 0;
        for (JsonNode f : findings) {
            if ("blocking".equals(f.path("severity").asText())) {
                blocking++;
            }
        }
        ObjectNode review = Json.object()
                .put("verdict", blocking == 0 ? "APPROVE" : "REQUEST_CHANGES")
                .put("reviewedHead", head)
                .put("filesChanged", changed.size());
        review.set("findings", findings);
        ArrayNode files = review.putArray("changedFiles");
        changed.forEach(files::add);
        AgentResult r = new AgentResult().artifact("review", review);
        r.summary = review.path("verdict").asText() + " with " + findings.size() + " findings";
        return r;
    }

    private static void finding(ArrayNode findings, String severity, String rule, String target, String message) {
        findings.addObject().put("severity", severity).put("rule", rule).put("target", target).put("message", message);
    }
}
