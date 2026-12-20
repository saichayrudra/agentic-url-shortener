package com.agentic.orchestrator.gates;

import com.agentic.orchestrator.audit.AuditLog;
import com.agentic.orchestrator.build.BuildResult;
import com.agentic.orchestrator.failure.Failure;
import com.agentic.orchestrator.failure.FailureClass;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.GraphValidator;
import com.agentic.orchestrator.graph.NodeSpec;
import com.agentic.orchestrator.graph.TaskExpander;
import com.agentic.orchestrator.state.ApprovalRecord;
import com.agentic.orchestrator.state.NodeState;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Registry of entry and exit gates. A gate returns a classified failure, so the router knows
 * whether to retry, route back, escalate or stop.
 */
public final class Gates {

    private final Map<String, Function<GateContext, GateResult>> gates = new LinkedHashMap<>();

    public Gates() {
        // entry gates
        gates.put("inputs_available", Gates::inputsAvailable);
        gates.put("budget_available", Gates::budgetAvailable);
        // exit gates
        gates.put("requirements_schema", Gates::requirementsSchema);
        gates.put("no_blocking_questions", Gates::noBlockingQuestions);
        gates.put("task_graph_valid", Gates::taskGraphValid);
        gates.put("design_covers_tasks", Gates::designCoversTasks);
        gates.put("policy_clean", Gates::policyClean);
        gates.put("compiles", Gates::compiles);
        gates.put("every_ac_has_test", Gates::everyAcHasTest);
        gates.put("tests_pass", Gates::testsPass);
        gates.put("no_blocking_findings", Gates::noBlockingFindings);
        gates.put("docs_updated", Gates::docsUpdated);
        gates.put("audit_chain_valid", Gates::auditChainValid);
        gates.put("approvals_current", Gates::approvalsCurrent);
        gates.put("release_criteria_met", Gates::releaseCriteriaMet);
    }

    public Set<String> names() {
        return gates.keySet();
    }

    public GateResult check(String name, GateContext ctx) {
        Function<GateContext, GateResult> gate = gates.get(name);
        if (gate == null) {
            return GateResult.fail(name, "unknown gate");
        }
        return gate.apply(ctx);
    }

    static GateResult inputsAvailable(GateContext ctx) {
        List<String> missing = new ArrayList<>();
        for (String input : ctx.node().inputs) {
            if (input.endsWith("*")) {
                continue;
            }
            if (ctx.artifacts().latest(input).isEmpty()) {
                missing.add(input);
            }
        }
        return missing.isEmpty() ? GateResult.pass("inputs_available", "all inputs present")
                : GateResult.fail("inputs_available", "missing inputs " + missing);
    }

    static GateResult budgetAvailable(GateContext ctx) {
        GraphSpec.Budgets b = ctx.staticGraph().budgets;
        if (ctx.run().totalAttempts > b.maxTotalAttempts || ctx.run().llmCalls >= b.maxLlmCalls) {
            return GateResult.fail("budget_available", Failure.of(FailureClass.BUDGET_EXHAUSTED,
                    "run budget used up: " + ctx.run().totalAttempts + " attempts, " + ctx.run().llmCalls
                            + " LLM calls"));
        }
        return GateResult.pass("budget_available", "within budget");
    }

    static GateResult requirementsSchema(GateContext ctx) {
        JsonNode r = ctx.artifact("requirements").orElse(null);
        if (r == null || r.path("acceptanceCriteria").isEmpty() || r.path("summary").asText().isBlank()) {
            return GateResult.fail("requirements_schema", "requirements need a summary and acceptance criteria");
        }
        for (JsonNode ac : r.path("acceptanceCriteria")) {
            if (ac.path("text").asText().length() < 10) {
                return GateResult.fail("requirements_schema", ac.path("id").asText() + " is too vague to test");
            }
        }
        return GateResult.pass("requirements_schema", r.path("acceptanceCriteria").size() + " testable criteria");
    }

    static GateResult noBlockingQuestions(GateContext ctx) {
        JsonNode r = ctx.artifact("requirements").orElseThrow();
        List<String> blocking = new ArrayList<>();
        for (JsonNode q : r.path("openQuestions")) {
            if (q.path("blocking").asBoolean()) {
                blocking.add(q.path("id").asText() + ": " + q.path("question").asText());
            }
        }
        if (blocking.isEmpty()) {
            return GateResult.pass("no_blocking_questions", "no blocking ambiguity");
        }
        Failure f = Failure.of(FailureClass.CLARIFICATION_NEEDED,
                blocking.size() + " blocking question(s) need a human answer", String.join("|", blocking),
                List.of()).withDetails(r.path("openQuestions"));
        return GateResult.fail("no_blocking_questions", f);
    }

    static GateResult taskGraphValid(GateContext ctx) {
        JsonNode plan = ctx.artifact("task_plan").orElseThrow();
        JsonNode req = ctx.artifacts().require("requirements");
        Set<String> acIds = new HashSet<>();
        req.path("acceptanceCriteria").forEach(a -> acIds.add(a.path("id").asText()));
        Set<String> taskIds = new LinkedHashSet<>();
        Set<String> coveredAcs = new HashSet<>();
        NodeSpec template = TaskExpander.template(ctx.staticGraph());
        List<String> problems = new ArrayList<>();
        int max = ctx.staticGraph().budgets.maxTasks;
        if (plan.path("tasks").size() > max) {
            problems.add("plan has " + plan.path("tasks").size() + " tasks; the limit is " + max);
        }
        for (JsonNode t : plan.path("tasks")) {
            String id = t.path("id").asText();
            if (!id.matches("T\\d+") || !taskIds.add(id)) {
                problems.add("task id '" + id + "' must be unique and look like T1");
            }
            for (JsonNode ac : t.path("acceptanceCriteria")) {
                if (!acIds.contains(ac.asText())) {
                    problems.add(id + " references unknown criterion " + ac.asText());
                }
                coveredAcs.add(ac.asText());
            }
            for (JsonNode f : t.path("files")) {
                String path = f.isTextual() ? f.asText() : f.path("path").asText();
                if (!matchesAny(template.writes, path)) {
                    problems.add(id + " plans to change " + path + ", outside " + template.writes);
                }
            }
        }
        Set<String> uncovered = new TreeSet<>(acIds);
        uncovered.removeAll(coveredAcs);
        if (!uncovered.isEmpty()) {
            problems.add("no task implements " + uncovered);
        }
        if (problems.isEmpty()) {
            GraphValidator.Result r = ctx.validator().validate(TaskExpander.expand(ctx.staticGraph(), plan));
            problems.addAll(r.errors());
        }
        return problems.isEmpty()
                ? GateResult.pass("task_graph_valid", taskIds.size() + " tasks form a valid graph")
                : GateResult.fail("task_graph_valid", String.join("; ", problems));
    }

    static GateResult designCoversTasks(GateContext ctx) {
        JsonNode design = ctx.artifact("design").orElseThrow();
        JsonNode plan = ctx.artifacts().require("task_plan");
        Set<String> planned = new TreeSet<>();
        plan.path("tasks").forEach(t -> planned.add(t.path("id").asText()));
        Set<String> designed = new TreeSet<>();
        List<String> problems = new ArrayList<>();
        for (JsonNode t : design.path("tasks")) {
            designed.add(t.path("id").asText());
            if (t.path("files").isEmpty()) {
                problems.add(t.path("id").asText() + " lists no files");
            }
            for (JsonNode f : t.path("files")) {
                String path = f.path("path").asText();
                String change = f.path("change").asText();
                boolean exists = ctx.workspace().existsAtBaseline(path);
                if ("modify".equals(change) && !exists) {
                    problems.add(path + " is marked modify but does not exist");
                } else if ("create".equals(change) && exists) {
                    problems.add(path + " is marked create but already exists");
                } else if (!"modify".equals(change) && !"create".equals(change)) {
                    problems.add(path + " has unknown change '" + change + "'");
                }
            }
        }
        if (!designed.equals(planned)) {
            problems.add("design covers " + designed + " but the plan has " + planned);
        }
        return problems.isEmpty() ? GateResult.pass("design_covers_tasks", "design matches plan and codebase")
                : GateResult.fail("design_covers_tasks", String.join("; ", problems));
    }

    static GateResult policyClean(GateContext ctx) {
        if (ctx.policy() == null || !ctx.policy().blocked()) {
            return GateResult.pass("policy_clean", ctx.policy() == null ? "no edits"
                    : ctx.policy().findings().size() + " findings, none blocking");
        }
        return GateResult.fail("policy_clean", Failure.of(FailureClass.POLICY_BLOCKED,
                "policy blocked: " + ctx.policy().blocking(), ctx.policy().signature(), List.of()));
    }

    static GateResult compiles(GateContext ctx) {
        BuildResult r = ctx.build().compile(ctx.workspace().root());
        if (r.success()) {
            return GateResult.pass("compiles", "main code compiles (" + r.durationMillis() + " ms)");
        }
        List<String> files = r.compileErrors().stream().map(e -> "file:" + e.substring(0, e.indexOf(':'))).distinct()
                .toList();
        String detail = r.compileErrors().isEmpty() ? r.outputTail() : String.join("\n", r.compileErrors());
        return GateResult.fail("compiles", Failure.of(FailureClass.COMPILE_MAIN, "compilation failed:\n" + detail,
                String.join("|", r.compileErrors().stream().map(e -> e.replaceAll(":\\d+:", ":")).sorted().toList()),
                files));
    }

    static GateResult everyAcHasTest(GateContext ctx) {
        JsonNode req = ctx.artifacts().require("requirements");
        JsonNode plan = ctx.artifact("test_plan").orElseThrow();
        StringBuilder testSource = new StringBuilder();
        if (ctx.pending() != null) {
            for (FileEdit e : ctx.pending().edits) {
                testSource.append(e.introducedText()).append('\n');
            }
        }
        List<String> problems = new ArrayList<>();
        for (JsonNode ac : req.path("acceptanceCriteria")) {
            String id = ac.path("id").asText();
            List<String> tests = new ArrayList<>();
            for (JsonNode m : plan.path("mappings")) {
                if (id.equals(m.path("ac").asText())) {
                    m.path("tests").forEach(t -> tests.add(t.asText()));
                }
            }
            if (tests.isEmpty()) {
                problems.add(id + " has no test");
            }
            for (String t : tests) {
                String method = t.contains("#") ? t.substring(t.indexOf('#') + 1) : "";
                if (method.isBlank() || !(testSource.toString().contains(" " + method + "(")
                        || existingTestHas(ctx, t, method))) {
                    problems.add(id + " maps to " + t + ", which is not in the written tests");
                }
            }
        }
        return problems.isEmpty() ? GateResult.pass("every_ac_has_test", "every criterion maps to a written test")
                : GateResult.fail("every_ac_has_test", String.join("; ", problems));
    }

    private static boolean existingTestHas(GateContext ctx, String testId, String method) {
        String cls = testId.contains("#") ? testId.substring(0, testId.indexOf('#')) : testId;
        String path = "src/test/java/" + cls.replace('.', '/') + ".java";
        return ctx.workspace().exists(path) && ctx.workspace().read(path).contains(" " + method + "(");
    }

    static GateResult testsPass(GateContext ctx) {
        JsonNode r = ctx.artifact("test_report").orElseThrow();
        List<String> compile = new ArrayList<>();
        r.path("compileErrors").forEach(e -> compile.add(e.asText()));
        if (!compile.isEmpty()) {
            boolean testCode = compile.stream().allMatch(e -> e.startsWith("src/test/"));
            List<String> hints = compile.stream().map(e -> "file:" + e.substring(0, e.indexOf(':'))).distinct().toList();
            return GateResult.fail("tests_pass", Failure.of(
                    testCode ? FailureClass.COMPILE_TEST : FailureClass.COMPILE_MAIN,
                    "build does not compile:\n" + String.join("\n", compile),
                    String.join("|", compile.stream().map(e -> e.replaceAll(":\\d+:", ":")).sorted().toList()), hints));
        }
        List<String> failing = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        for (JsonNode t : r.path("tests")) {
            String status = t.path("status").asText();
            if ("failed".equals(status) || "error".equals(status)) {
                failing.add(t.path("id").asText());
                lines.add(t.path("id").asText() + ": " + t.path("message").asText(""));
            }
        }
        if (!failing.isEmpty()) {
            List<String> hints = new ArrayList<>();
            JsonNode plan = ctx.artifacts().content("test_plan").orElse(null);
            for (String id : failing) {
                hints.add("test:" + id);
                if (plan != null) {
                    for (JsonNode m : plan.path("mappings")) {
                        for (JsonNode t : m.path("tests")) {
                            if (t.asText().equals(id)) {
                                hints.add("ac:" + m.path("ac").asText());
                            }
                        }
                    }
                }
            }
            return GateResult.fail("tests_pass", Failure.of(FailureClass.TEST_FAILURE,
                    failing.size() + " test(s) failed:\n" + String.join("\n", lines),
                    String.join("|", failing.stream().sorted().toList()), hints));
        }
        if (r.path("testsRun").asInt() == 0 || !r.path("success").asBoolean()) {
            return GateResult.fail("tests_pass", "the build did not run any tests successfully");
        }
        return GateResult.pass("tests_pass", r.path("testsRun").asInt() + " tests passed");
    }

    static GateResult noBlockingFindings(GateContext ctx) {
        JsonNode review = ctx.artifact("review").orElseThrow();
        List<String> blocking = new ArrayList<>();
        List<String> hints = new ArrayList<>();
        for (JsonNode f : review.path("findings")) {
            if ("blocking".equals(f.path("severity").asText())) {
                blocking.add(f.path("rule").asText() + " " + f.path("target").asText() + ": " + f.path("message").asText());
                String target = f.path("target").asText();
                hints.add(target.startsWith("AC") ? "ac:" + target : "file:" + target);
            }
        }
        return blocking.isEmpty() ? GateResult.pass("no_blocking_findings", "review approved")
                : GateResult.fail("no_blocking_findings", Failure.of(FailureClass.REVIEW_BLOCKING,
                        "review blocked:\n" + String.join("\n", blocking), String.join("|", blocking), hints));
    }

    static GateResult docsUpdated(GateContext ctx) {
        List<FileEdit> edits = ctx.pending() == null ? List.of() : ctx.pending().edits;
        if (edits.isEmpty()) {
            return GateResult.fail("docs_updated", "no documentation was changed");
        }
        return GateResult.pass("docs_updated", edits.size() + " doc file(s) updated"
                + (ctx.pending().degraded ? " (degraded fallback)" : ""));
    }

    static GateResult auditChainValid(GateContext ctx) {
        AuditLog.Verification v = AuditLog.verify(ctx.runDir().resolve(AuditLog.FILE));
        return v.valid() ? GateResult.pass("audit_chain_valid", v.events() + " events, chain intact")
                : GateResult.fail("audit_chain_valid", "audit log broken at event " + v.brokenAtSeq() + ": " + v.reason());
    }

    static GateResult approvalsCurrent(GateContext ctx) {
        List<String> problems = new ArrayList<>();
        for (NodeState n : ctx.run().nodes.values()) {
            if ("REQUIRED".equals(n.approvalStatus) || "STALE".equals(n.approvalStatus)) {
                problems.add(n.id + " approval is " + n.approvalStatus);
            }
            if ("APPROVED".equals(n.approvalStatus)) {
                ApprovalRecord a = ctx.run().approval(n.approvalId);
                if (a.status != ApprovalRecord.Status.APPROVED) {
                    problems.add(n.id + " approval " + a.id + " is " + a.status);
                }
            }
        }
        return problems.isEmpty() ? GateResult.pass("approvals_current", "all approvals current")
                : GateResult.fail("approvals_current", String.join("; ", problems));
    }

    static GateResult releaseCriteriaMet(GateContext ctx) {
        JsonNode report = ctx.artifact("release_report").orElseThrow();
        if ("GO".equals(report.path("recommendation").asText())) {
            return GateResult.pass("release_criteria_met", "release checks passed");
        }
        List<String> failed = new ArrayList<>();
        report.path("checks").forEach(c -> {
            if (!c.path("passed").asBoolean()) {
                failed.add(c.path("id").asText() + " (" + c.path("detail").asText() + ")");
            }
        });
        return GateResult.fail("release_criteria_met", "NO_GO: " + failed);
    }

    static boolean matchesAny(List<String> globs, String path) {
        for (String g : globs) {
            if (FileSystems.getDefault().getPathMatcher("glob:" + g).matches(Path.of(path))) {
                return true;
            }
        }
        return false;
    }
}
