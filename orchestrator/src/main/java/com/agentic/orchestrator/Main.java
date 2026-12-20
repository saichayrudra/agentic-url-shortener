package com.agentic.orchestrator;

import com.agentic.orchestrator.agents.AgentRegistry;
import com.agentic.orchestrator.audit.AuditLog;
import com.agentic.orchestrator.build.MavenBuildRunner;
import com.agentic.orchestrator.engine.Orchestrator;
import com.agentic.orchestrator.engine.RunConfig;
import com.agentic.orchestrator.engine.Scenario;
import com.agentic.orchestrator.gates.Gates;
import com.agentic.orchestrator.graph.GraphLoader;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.GraphValidator;
import com.agentic.orchestrator.llm.AnthropicLlmClient;
import com.agentic.orchestrator.llm.LlmClient;
import com.agentic.orchestrator.llm.RecordingLlmClient;
import com.agentic.orchestrator.llm.ReplayLlmClient;
import com.agentic.orchestrator.metrics.MetricsCalculator;
import com.agentic.orchestrator.state.ApprovalRecord;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.state.RunStatus;
import com.agentic.orchestrator.state.StateStore;
import com.agentic.orchestrator.util.Json;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Command line entry point.
 *
 * <pre>
 * run --scenario DIR [--source DIR] [--runs DIR] [--run-id ID] [--mode replay|live|record]
 *     [--recording authored|live] [--fault NAME] [--decisions scripted|manual] [--graph FILE] [--offline]
 *     [--interactive --by NAME]   (with manual decisions: ask at the console instead of exiting)
 * status RUN_DIR
 * approve RUN_DIR APPROVAL_ID --by NAME [--comment TEXT]
 * reject  RUN_DIR APPROVAL_ID --by NAME --comment TEXT
 * answer  RUN_DIR APPROVAL_ID --by NAME --answer "Q1=..." [--answer "Q2=..."]
 * resume  RUN_DIR [--offline] [--interactive --by NAME]
 * verify  RUN_DIR
 * export  RUN_DIR DEST_DIR      (evidence without the workspace, after verifying the audit chain)
 * metrics RUN_DIR
 * validate-graph [FILE]
 * </pre>
 *
 * Exit codes: 0 completed or ok, 2 safe-stopped, 3 paused for a human, 1 error.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        // Progress lines use symbols; do not depend on the platform's default console charset.
        System.setOut(new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true,
                java.nio.charset.StandardCharsets.UTF_8));
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException | IllegalStateException e) {
            System.err.println("error: " + e.getMessage());
            System.exit(1);
        }
    }

    public static int run(String[] args) {
        if (args.length == 0) {
            System.out.println(usage());
            return 1;
        }
        Map<String, List<String>> opts = options(args);
        List<String> pos = opts.getOrDefault("", List.of());
        return switch (args[0]) {
            case "run" -> start(opts);
            case "resume" -> resume(Path.of(arg(pos, 1, "RUN_DIR")), opts);
            case "status" -> status(Path.of(arg(pos, 1, "RUN_DIR")));
            case "approve", "reject", "answer" -> decide(args[0], Path.of(arg(pos, 1, "RUN_DIR")), arg(pos, 2, "APPROVAL_ID"), opts);
            case "verify" -> verify(Path.of(arg(pos, 1, "RUN_DIR")));
            case "export" -> export(Path.of(arg(pos, 1, "RUN_DIR")), Path.of(arg(pos, 2, "DEST_DIR")));
            case "metrics" -> {
                System.out.println(Json.pretty(MetricsCalculator.fromRunDir(Path.of(arg(pos, 1, "RUN_DIR")))));
                yield 0;
            }
            case "validate-graph" -> validateGraph(pos.size() > 1 ? Path.of(pos.get(1)) : null);
            default -> {
                System.out.println(usage());
                yield 1;
            }
        };
    }

    private static int start(Map<String, List<String>> opts) {
        Path scenarioDir = Path.of(required(opts, "scenario"));
        Path source = Path.of(opt(opts, "source", "url-shortener"));
        Path runs = Path.of(opt(opts, "runs", "runs"));
        String mode = opt(opts, "mode", "replay");
        String fault = opt(opts, "fault", null);
        String decisions = opt(opts, "decisions", "scripted");
        Path graphFile = opts.containsKey("graph") ? Path.of(required(opts, "graph")) : null;
        RunConfig config = new RunConfig(scenarioDir, source, runs, opt(opts, "run-id", null), mode, fault, decisions,
                graphFile, opts.containsKey("offline"));
        GraphSpec graph = graphFile == null ? GraphLoader.loadDefault() : GraphLoader.load(graphFile);
        Scenario scenario = Scenario.load(scenarioDir);
        String recording = opt(opts, "recording", "authored");
        if ("record".equals(mode)) {
            if (fault != null) {
                throw new IllegalArgumentException("fault overlays are authored; they cannot be recorded");
            }
            recording = "live";
        }
        LlmClient llm = llm(mode, scenario, fault, recording); // fails here, before anything is touched, without a key
        if ("record".equals(mode)) {
            scenario.clearLiveRecordings(); // a new recording replaces the previous one completely
        }
        Orchestrator o = Orchestrator.create(config, graph, AgentRegistry.standard(), llm,
                new MavenBuildRunner(config.mavenOffline(), 900), Clock.systemUTC());
        o.state().recording = recording;
        System.out.println("run " + o.state().runId + " (" + scenario.title + ") in " + o.runDir());
        System.out.println("agents: " + switch (mode) {
            case "replay" -> "live".equals(recording) ? "replaying answers recorded from the Anthropic API"
                    : "replaying answers authored offline (not model output)";
            case "record" -> "calling the Anthropic API and recording every answer";
            default -> "calling the Anthropic API";
        });
        if (scenario.notice != null && !scenario.notice.isBlank() && fault == null && !"live".equals(recording)) {
            System.out.println("note: " + scenario.notice.strip());
        }
        if (fault != null) {
            System.out.println("note: injected fault '" + fault + "': " + scenario.faultDescription(fault));
        }
        o.onLog(System.out::println);
        return runInteractively(o.run(), o.runDir(), opts);
    }

    /**
     * With --interactive, a paused run asks the person at the console for each pending decision,
     * records it exactly like the approve/reject/answer commands (source "console"), and resumes.
     */
    private static int runInteractively(RunStatus status, Path runDir, Map<String, List<String>> opts) {
        if (!opts.containsKey("interactive")) {
            return finish(status, runDir);
        }
        String by = required(opts, "by");
        java.io.BufferedReader in = new java.io.BufferedReader(
                new java.io.InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8));
        while (status == RunStatus.PAUSED) {
            RunState s = StateStore.load(runDir);
            for (ApprovalRecord a : s.approvals) {
                if (a.status == ApprovalRecord.Status.PENDING) {
                    promptDecision(runDir, a, by, in);
                }
            }
            RunState after = StateStore.load(runDir);
            Scenario scenario = Scenario.load(Path.of(after.scenarioDir));
            Orchestrator o = Orchestrator.resume(runDir, GraphLoader.loadDefault(), AgentRegistry.standard(),
                    llm(after.mode, scenario, after.fault, after.recording == null ? "authored" : after.recording),
                    new MavenBuildRunner(opts.containsKey("offline"), 900), Clock.systemUTC());
            o.onLog(System.out::println);
            System.out.println("resuming " + after.runId);
            status = o.run();
        }
        return finish(status, runDir);
    }

    private static void promptDecision(Path runDir, ApprovalRecord a, String by, java.io.BufferedReader in) {
        System.out.println();
        System.out.println("=== " + a.id + ": " + a.kind + " for " + a.nodeId
                + (a.riskLevel == null ? "" : " (risk " + a.riskLevel + ")"));
        System.out.println("    " + a.reason);
        Path proposal = runDir.resolve("artifacts").resolve("proposal_" + a.nodeId.replaceAll("[^A-Za-z0-9._-]", "_"));
        if (java.nio.file.Files.isDirectory(proposal)) {
            System.out.println("    proposal to review: " + proposal);
        }
        try {
            if (a.kind == ApprovalRecord.Kind.CLARIFICATION) {
                Map<String, String> answers = new LinkedHashMap<>();
                for (String q : a.questions) {
                    String qid = q.contains(":") ? q.substring(0, q.indexOf(':')).strip() : "Q" + (answers.size() + 1);
                    System.out.println("  " + q);
                    String answer = "";
                    while (answer.isBlank()) {
                        System.out.print("  your answer to " + qid + ": ");
                        System.out.flush();
                        answer = readLine(in);
                    }
                    answers.put(qid, answer.strip());
                }
                applyDecision(runDir, a.id, "answer", by, null, answers, "console");
                return;
            }
            while (true) {
                System.out.print("  approve or reject? [a/r]: ");
                System.out.flush();
                String choice = readLine(in).strip().toLowerCase(java.util.Locale.ROOT);
                if (choice.startsWith("a")) {
                    System.out.print("  comment (optional): ");
                    System.out.flush();
                    String c = readLine(in).strip();
                    applyDecision(runDir, a.id, "approve", by, c.isEmpty() ? null : c, null, "console");
                    return;
                }
                if (choice.startsWith("r")) {
                    String c = "";
                    while (c.isBlank()) {
                        System.out.print("  what should change? (required): ");
                        System.out.flush();
                        c = readLine(in).strip();
                    }
                    applyDecision(runDir, a.id, "reject", by, c, null, "console");
                    return;
                }
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("cannot read the console: " + e.getMessage(), e);
        }
    }

    private static String readLine(java.io.BufferedReader in) throws java.io.IOException {
        String line = in.readLine();
        if (line == null) {
            throw new IllegalStateException("console closed before the decision was given");
        }
        return line;
    }

    private static int resume(Path runDir, Map<String, List<String>> opts) {
        RunState s = StateStore.load(runDir);
        Scenario scenario = Scenario.load(Path.of(s.scenarioDir));
        Orchestrator o = Orchestrator.resume(runDir, GraphLoader.loadDefault(), AgentRegistry.standard(),
                llm(s.mode, scenario, s.fault, s.recording == null ? "authored" : s.recording), new MavenBuildRunner(opts.containsKey("offline"), 900), Clock.systemUTC());
        o.onLog(System.out::println);
        System.out.println("resuming " + s.runId);
        return runInteractively(o.run(), runDir, opts);
    }

    private static LlmClient llm(String mode, Scenario scenario, String fault, String recording) {
        return switch (mode) {
            case "replay" -> new ReplayLlmClient(scenario.cassetteDirs(fault, recording));
            case "live" -> AnthropicLlmClient.fromEnv();
            case "record" -> new RecordingLlmClient(AnthropicLlmClient.fromEnv(), scenario.liveCassetteDir());
            default -> throw new IllegalArgumentException("unknown mode " + mode);
        };
    }

    /** Copies a run's evidence (everything but the workspace) so it can be committed. */
    static int export(Path runDir, Path dest) {
        AuditLog.Verification v = AuditLog.verify(runDir.resolve(AuditLog.FILE));
        if (!v.valid()) {
            System.err.println("refusing to export: audit chain broken at event " + v.brokenAtSeq() + ": " + v.reason());
            return 1;
        }
        Path src = runDir.toAbsolutePath().normalize();
        try (java.util.stream.Stream<Path> walk = java.nio.file.Files.walk(src)) {
            for (Path p : walk.toList()) {
                Path rel = src.relativize(p);
                if (!rel.toString().isEmpty() && rel.getName(0).toString().equals("workspace")) {
                    continue;
                }
                Path target = dest.resolve(rel.toString());
                if (java.nio.file.Files.isDirectory(p)) {
                    java.nio.file.Files.createDirectories(target);
                } else {
                    java.nio.file.Files.copy(p, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("export failed: " + e.getMessage(), e);
        }
        System.out.println("exported " + v.events() + " verified events and the run's evidence to " + dest);
        return 0;
    }

    private static int finish(RunStatus status, Path runDir) {
        System.out.println("outcome: " + status + "  (report: " + runDir.resolve("report.md") + ")");
        if (status == RunStatus.PAUSED) {
            RunState s = StateStore.load(runDir);
            s.approvals.stream().filter(a -> a.status == ApprovalRecord.Status.PENDING).forEach(a -> {
                System.out.println("  waiting: " + a.id + " " + a.kind + " for " + a.nodeId + " - " + a.reason);
                if (a.questions != null) {
                    a.questions.forEach(q -> System.out.println("    " + q));
                }
            });
            System.out.println("  decide with: approve|reject|answer " + runDir + " <ID> --by <name>, then resume");
        }
        return switch (status) {
            case COMPLETED -> 0;
            case SAFE_STOPPED -> 2;
            case PAUSED -> 3;
            default -> 1;
        };
    }

    private static int status(Path runDir) {
        RunState s = StateStore.load(runDir);
        System.out.println(s.runId + ": " + s.status + (s.stopReason != null ? " (" + s.stopReason + ")" : ""));
        s.nodes.values().forEach(n -> System.out.printf("  %-28s %-18s attempts=%d approval=%s%n", n.id, n.status,
                n.attempts, n.approvalStatus));
        s.approvals.forEach(a -> System.out.printf("  %s %-15s %-9s node=%s%n", a.id, a.kind, a.status, a.nodeId));
        return 0;
    }

    private static int decide(String verb, Path runDir, String id, Map<String, List<String>> opts) {
        Map<String, String> answers = new LinkedHashMap<>();
        for (String a : opts.getOrDefault("answer", List.of())) {
            int eq = a.indexOf('=');
            if (eq < 1) {
                throw new IllegalArgumentException("--answer must look like Q1=text");
            }
            answers.put(a.substring(0, eq), a.substring(eq + 1));
        }
        applyDecision(runDir, id, verb, required(opts, "by"), opt(opts, "comment", null), answers, "cli");
        System.out.println("run `resume " + runDir + "` to continue");
        return 0;
    }

    /** Records one human decision in the run's state and audit log. */
    static void applyDecision(Path runDir, String id, String verb, String by, String comment,
            Map<String, String> answers, String source) {
        RunState s = StateStore.load(runDir);
        ApprovalRecord rec = s.approval(id);
        if (rec.status != ApprovalRecord.Status.PENDING) {
            throw new IllegalStateException(id + " is already " + rec.status);
        }
        rec.decidedBy = by;
        rec.comment = comment;
        rec.source = source;
        rec.decidedAt = Clock.systemUTC().instant();
        switch (verb) {
            case "approve" -> {
                requireKind(rec, false);
                rec.status = ApprovalRecord.Status.APPROVED;
            }
            case "reject" -> {
                requireKind(rec, false);
                if (rec.comment == null) {
                    throw new IllegalArgumentException("a rejection needs --comment explaining what to change");
                }
                rec.status = ApprovalRecord.Status.REJECTED;
            }
            default -> {
                requireKind(rec, true);
                if (answers == null || answers.isEmpty()) {
                    throw new IllegalArgumentException("give at least one --answer Q1=text");
                }
                rec.answers = answers;
                rec.status = ApprovalRecord.Status.ANSWERED;
            }
        }
        AuditLog audit = new AuditLog(runDir, Clock.systemUTC(), s.runId, s.workflowId, () -> s.requirementVersion);
        Orchestrator.recordDecision(audit, rec);
        StateStore.save(runDir, s);
        System.out.println(id + " " + rec.status + " by " + rec.decidedBy + " (" + source + ")");
    }

    private static void requireKind(ApprovalRecord rec, boolean clarification) {
        boolean isClar = rec.kind == ApprovalRecord.Kind.CLARIFICATION;
        if (isClar != clarification) {
            throw new IllegalArgumentException(rec.id + " is a " + rec.kind + "; use "
                    + (isClar ? "answer" : "approve or reject"));
        }
    }

    private static int verify(Path runDir) {
        AuditLog.Verification v = AuditLog.verify(runDir.resolve(AuditLog.FILE));
        System.out.println((v.valid() ? "VALID: " : "BROKEN: ") + v.events() + " events, " + v.reason()
                + (v.brokenAtSeq() != null ? " at event " + v.brokenAtSeq() : ""));
        return v.valid() ? 0 : 1;
    }

    private static int validateGraph(Path file) {
        GraphSpec g = file == null ? GraphLoader.loadDefault() : GraphLoader.load(file);
        GraphValidator.Result r = new GraphValidator(AgentRegistry.standard().names(), new Gates().names()).validate(g);
        if (!r.valid()) {
            r.errors().forEach(e -> System.out.println("ERROR " + e));
            return 1;
        }
        System.out.println("graph " + g.workflowId() + " is valid: " + g.nodes.size() + " nodes");
        for (int i = 0; i < r.waves().size(); i++) {
            System.out.println("  wave " + (i + 1) + ": " + r.waves().get(i));
        }
        return 0;
    }

    static Map<String, List<String>> options(String[] args) {
        Map<String, List<String>> out = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--")) {
                String key = a.substring(2);
                String value = i + 1 < args.length && !args[i + 1].startsWith("--") ? args[++i] : "true";
                out.computeIfAbsent(key, k -> new ArrayList<>()).add(value);
            } else {
                out.computeIfAbsent("", k -> new ArrayList<>()).add(a);
            }
        }
        return out;
    }

    private static String arg(List<String> pos, int i, String name) {
        if (pos.size() <= i) {
            throw new IllegalArgumentException("missing " + name + "\n" + usage());
        }
        return pos.get(i);
    }

    private static String required(Map<String, List<String>> opts, String key) {
        String v = opt(opts, key, null);
        if (v == null) {
            throw new IllegalArgumentException("--" + key + " is required");
        }
        return v;
    }

    private static String opt(Map<String, List<String>> opts, String key, String def) {
        List<String> v = opts.get(key);
        return v == null || v.isEmpty() ? def : v.getLast();
    }

    private static String usage() {
        return """
                usage: orchestrator <command>
                  run --scenario DIR [--source url-shortener] [--runs runs] [--mode replay|live|record]
                      [--recording authored|live] [--fault NAME] [--decisions scripted|manual] [--run-id ID]
                      [--graph FILE] [--offline] [--interactive --by NAME]
                  status RUN_DIR | resume RUN_DIR | verify RUN_DIR | metrics RUN_DIR
                  export RUN_DIR DEST_DIR
                  approve RUN_DIR ID --by NAME [--comment TEXT]
                  reject  RUN_DIR ID --by NAME --comment TEXT
                  answer  RUN_DIR ID --by NAME --answer Q1=TEXT [--answer Q2=TEXT]
                  validate-graph [FILE]""";
    }
}
