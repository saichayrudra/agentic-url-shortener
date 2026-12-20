package com.agentic.orchestrator.support;

import com.agentic.orchestrator.agents.AgentOutputException;
import com.agentic.orchestrator.agents.AgentRegistry;
import com.agentic.orchestrator.agents.AgentResult;
import com.agentic.orchestrator.engine.Orchestrator;
import com.agentic.orchestrator.engine.RunConfig;
import com.agentic.orchestrator.graph.GraphLoader;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.Impact;
import com.agentic.orchestrator.llm.ReplayLlmClient;
import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.FileEdit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the real engine, real graph, real gates, policy, router, audit and the deterministic
 * agents, with the model-backed agents replaced by small fakes and Maven by a fake runner.
 */
public class TestHarness {

    public final Path root;
    public final Path source;
    public final Path scenario;
    public final FakeBuildRunner build = new FakeBuildRunner();
    public final GraphSpec graph = GraphLoader.loadDefault();
    public Impact designRisk = Impact.LOW;
    public boolean ambiguous;
    public boolean secretInT1;
    public boolean docsAlwaysFail;
    public long planningSleepMillis;
    /** Plan T2 on top of T1 (T2 depends on T1). */
    public boolean t2DependsOnT1;
    public final AtomicInteger t2Generations = new AtomicInteger();

    public TestHarness(Path root) {
        this.root = root;
        this.source = root.resolve("project");
        this.scenario = root.resolve("scenario");
        write(source.resolve("src/main/java/demo/App.java"), "package demo;\npublic class App {}\n");
        write(source.resolve("src/test/java/demo/AppTest.java"),
                "package demo;\nclass AppTest { @Test void existing() {} }\n");
        write(source.resolve("README.md"), "# Demo\n");
        write(scenario.resolve("scenario.yaml"), "id: demo\ntitle: Demo\ntype: greenfield\n");
        write(scenario.resolve("requirement.md"), "Add a feature.\n");
        decisions("decisions: []\n");
    }

    public void decisions(String yaml) {
        write(scenario.resolve("human-decisions.yaml"), yaml);
    }

    public Orchestrator create(String runId, String decisionsMode) {
        RunConfig config = new RunConfig(scenario, source, root.resolve("runs"), runId, "replay", null,
                decisionsMode, null, true);
        return Orchestrator.create(config, graph, agents(), new ReplayLlmClient(List.of(scenario.resolve("cassettes"))),
                build, Clock.systemUTC());
    }

    public Orchestrator resume(String runId) {
        return Orchestrator.resume(root.resolve("runs").resolve(runId), graph, agents(),
                new ReplayLlmClient(List.of(scenario.resolve("cassettes"))), build, Clock.systemUTC());
    }

    public AgentRegistry agents() {
        AgentRegistry r = AgentRegistry.standard();
        r.register(new FakeAgent("requirement-analysis", ctx -> {
            JsonNode src = ctx.artifacts().require("requirement_source");
            ObjectNode req = (ObjectNode) Json.parse("""
                    {"title":"Feature","summary":"Add the feature","changeType":"greenfield",
                     "acceptanceCriteria":[{"id":"AC1","text":"feature A answers 302 for known codes"},
                                           {"id":"AC2","text":"feature B answers 410 for expired codes"}]}""");
            req.putArray("nonFunctional");
            var qs = req.putArray("openQuestions");
            if (ambiguous && src.path("clarifications").isEmpty()) {
                qs.addObject().put("id", "Q1").put("question", "Which behaviour?").put("blocking", true)
                        .putArray("options").add("a").add("b");
            }
            if (!src.path("amendments").isEmpty()) {
                ((ObjectNode) req.path("acceptanceCriteria").get(1)).put("text",
                        "feature B answers 410 for expired AND deactivated codes");
            }
            return new AgentResult().artifact("requirements", req).decision("normalized", "test");
        }));
        r.register(new FakeAgent("planning", ctx -> {
            sleep(planningSleepMillis);
            return new AgentResult().artifact("task_plan", Json.parse("""
                    {"sequencingRationale":"independent",
                     "tasks":[{"id":"T1","title":"A","dependsOn":[],"acceptanceCriteria":["AC1"],
                               "files":["src/main/java/demo/Feature.java"]},
                              {"id":"T2","title":"B","dependsOn":%s,"acceptanceCriteria":["AC2"],
                               "files":["src/main/java/demo/Other.java"]}]}""".formatted(
                    t2DependsOnT1 ? "[\"T1\"]" : "[]")));
        }));
        r.register(new FakeAgent("architecture", ctx -> {
            AgentResult res = new AgentResult().artifact("design", Json.parse("""
                    {"summary":"two classes","riskLevel":"%s","risks":[{"risk":"r","mitigation":"m"}],
                     "tasks":[{"id":"T1","approach":"class Feature","files":[{"path":"src/main/java/demo/Feature.java","change":"create"}]},
                              {"id":"T2","approach":"class Other","files":[{"path":"src/main/java/demo/Other.java","change":"create"}]}]}"""
                    .formatted(designRisk)));
            res.declaredRisk = designRisk;
            return res;
        }));
        r.register(new FakeAgent("code-generation", ctx -> {
            String task = ctx.node().taskId;
            JsonNode slice = ctx.artifacts().require("task:" + task);
            String cls = task.equals("T1") ? "Feature" : "Other";
            String body = "package demo;\n// " + slice.path("acceptanceCriteria").toString().hashCode() + "\npublic class "
                    + cls + " {" + (task.equals("T2") ? " int generation = " + t2Generations.incrementAndGet() + ";" : "")
                    + (task.equals("T1") && secretInT1 ? " String password = \"supersecretvalue\";" : "") + " }\n";
            AgentResult res = new AgentResult().artifact("code_changes:" + task,
                    Json.object().put("task", task).put("content", body));
            res.edits.add(FileEdit.create("src/main/java/demo/" + cls + ".java", body));
            res.summary = "wrote " + cls;
            return res;
        }));
        r.register(new FakeAgent("testing", ctx -> {
            AgentResult res = new AgentResult().artifact("test_plan", Json.parse("""
                    {"mappings":[{"ac":"AC1","tests":["demo.FeatureTest#a"]},{"ac":"AC2","tests":["demo.FeatureTest#b"]}]}"""));
            res.edits.add(FileEdit.create("src/test/java/demo/FeatureTest.java",
                    "package demo;\nclass FeatureTest { @Test void a() {} @Test void b() {} }\n"));
            return res;
        }));
        r.register(new FakeAgent("documentation", ctx -> {
            if (docsAlwaysFail) {
                throw new AgentOutputException("missing required field 'edits'");
            }
            AgentResult res = new AgentResult().artifact("docs_changes", Json.object().put("degraded", false));
            res.edits.add(FileEdit.create("docs/feature.md", "# Feature\n"));
            return res;
        }));
        return r;
    }

    private static void sleep(long ms) {
        if (ms > 0) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static void write(Path p, String content) {
        try {
            Files.createDirectories(p.getParent());
            Files.writeString(p, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
