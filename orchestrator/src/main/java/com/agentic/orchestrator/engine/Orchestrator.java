package com.agentic.orchestrator.engine;

import com.agentic.orchestrator.agents.Agent;
import com.agentic.orchestrator.agents.AgentContext;
import com.agentic.orchestrator.agents.AgentOutputException;
import com.agentic.orchestrator.agents.AgentRegistry;
import com.agentic.orchestrator.agents.AgentResult;
import com.agentic.orchestrator.agents.LlmCaller;
import com.agentic.orchestrator.audit.AuditLog;
import com.agentic.orchestrator.build.BuildRunner;
import com.agentic.orchestrator.context.Artifact;
import com.agentic.orchestrator.context.ArtifactStore;
import com.agentic.orchestrator.failure.Failure;
import com.agentic.orchestrator.failure.FailureClass;
import com.agentic.orchestrator.failure.FailureRouter;
import com.agentic.orchestrator.failure.RouteDecision;
import com.agentic.orchestrator.gates.GateContext;
import com.agentic.orchestrator.gates.GateResult;
import com.agentic.orchestrator.gates.Gates;
import com.agentic.orchestrator.graph.ApprovalPolicy;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.GraphValidator;
import com.agentic.orchestrator.graph.Impact;
import com.agentic.orchestrator.graph.NodeSpec;
import com.agentic.orchestrator.graph.TaskExpander;
import com.agentic.orchestrator.llm.LlmClient;
import com.agentic.orchestrator.llm.LlmException;
import com.agentic.orchestrator.llm.LlmRequest;
import com.agentic.orchestrator.llm.LlmResponse;
import com.agentic.orchestrator.metrics.MetricsCalculator;
import com.agentic.orchestrator.metrics.RunMetrics;
import com.agentic.orchestrator.policy.PolicyEngine;
import com.agentic.orchestrator.policy.PolicyReport;
import com.agentic.orchestrator.state.ApprovalRecord;
import com.agentic.orchestrator.state.NodeState;
import com.agentic.orchestrator.state.NodeStatus;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.state.RunStatus;
import com.agentic.orchestrator.state.StateStore;
import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.PatchConflictException;
import com.agentic.orchestrator.workspace.Workspace;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * The coordinator. One thread owns all run state; agents and tools run on virtual threads and
 * report back. Every transition is written to the hash-chained audit log and the state file,
 * so a run can pause for a human and resume later in another process.
 *
 * <p>Per node: entry gates, agent proposal, policy check, (approval), apply with a git
 * checkpoint, exit gates, success. A failure anywhere is classified and handed to the
 * {@link FailureRouter}, which decides retry, route-back with rollback, fallback, escalation
 * to a human, or safe stop.
 */
public class Orchestrator {

    enum Phase { PROPOSE, APPLY }

    sealed interface Outcome permits Succeeded, NeedsApproval, Failed {
        String nodeId();
    }

    record Succeeded(String nodeId, AgentResult result, Map<String, String> inputs, PolicyReport policy,
            Impact risk, List<String> changed, String commit) implements Outcome {
    }

    record NeedsApproval(String nodeId, AgentResult result, Map<String, String> inputs, PolicyReport policy,
            Impact risk, String why) implements Outcome {
    }

    record Failed(String nodeId, Failure failure) implements Outcome {
    }

    private record Running(Future<Outcome> future, Instant deadline) {
    }

    /** What is stored for a pending approval so the apply step can run after a pause. */
    public static class Proposal {
        public AgentResult result;
        public Map<String, String> inputs;
        public PolicyReport policy;
        public Impact risk;
    }

    private final RunState state;
    private final Path runDir;
    private final GraphSpec staticGraph;
    private final Scenario scenario;
    private final Scenario.Decisions decisions;
    private final ArtifactStore store;
    private final AuditLog audit;
    private final Workspace workspace;
    private final AgentRegistry agents;
    /** How long the coordinator waits for a timed-out worker to release the workspace (tests lower it). */
    static long lockWaitSeconds = 30;

    private final Gates gates;
    private final GraphValidator validator;
    private final PolicyEngine policy = new PolicyEngine();
    private final FailureRouter router;
    private final LlmClient llm;
    private final BuildRunner build;
    private final Clock clock;
    private final AtomicInteger llmCalls;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final CompletionService<Outcome> completions = new ExecutorCompletionService<>(executor);
    private final Map<String, Running> running = new LinkedHashMap<>();
    private final Map<String, String> nextReason = new LinkedHashMap<>();
    private final Set<String> useFallback = new HashSet<>();
    private Consumer<String> log = s -> { };

    Orchestrator(RunState state, Path runDir, GraphSpec staticGraph, Scenario scenario, ArtifactStore store,
            AuditLog audit, Workspace workspace, AgentRegistry agents, LlmClient llm, BuildRunner build, Clock clock) {
        this.state = state;
        this.runDir = runDir;
        this.staticGraph = staticGraph;
        this.scenario = scenario;
        this.decisions = scenario.decisions();
        this.store = store;
        this.audit = audit;
        this.workspace = workspace;
        this.agents = agents;
        this.gates = new Gates();
        this.validator = new GraphValidator(agents.names(), gates.names());
        this.router = new FailureRouter(this::resolveOwners);
        this.llm = llm;
        this.build = build;
        this.clock = clock;
        this.llmCalls = new AtomicInteger(state.llmCalls);
    }

    public Orchestrator onLog(Consumer<String> sink) {
        this.log = sink;
        return this;
    }

    // ------------------------------------------------------------------ creation and resume

    /** Creates the run directory, isolated workspace and initial state, after validating the graph. */
    public static Orchestrator create(RunConfig config, GraphSpec graph, AgentRegistry agents, LlmClient llm,
            BuildRunner build, Clock clock) {
        Scenario scenario = Scenario.load(config.scenarioDir());
        GraphValidator.Result validation = new GraphValidator(agents.names(), new Gates().names()).validate(graph);
        if (!validation.valid()) {
            throw new IllegalArgumentException("graph is invalid: " + validation.errors());
        }
        String runId = config.runId() != null ? config.runId()
                : scenario.id + "-" + clock.instant().toString().replaceAll("[^0-9]", "").substring(0, 14);
        Path runDir = config.runsDir().resolve(runId).toAbsolutePath();
        if (runDir.toFile().exists()) {
            throw new IllegalArgumentException("run directory already exists: " + runDir);
        }
        Workspace ws = Workspace.create(config.sourceDir(), runDir.resolve("workspace"));

        RunState state = new RunState();
        state.runId = runId;
        state.workflowId = graph.workflowId();
        state.scenarioId = scenario.id;
        state.scenarioDir = scenario.dir.toString();
        state.mode = config.mode();
        state.fault = config.fault();
        state.decisionsMode = config.decisionsMode();
        state.createdAt = clock.instant();
        state.baselineCommit = ws.head();
        state.graph = graph.copy();
        for (NodeSpec n : graph.nodes) {
            NodeState ns = new NodeState();
            ns.id = n.id;
            ns.agent = n.agent;
            ns.dependsOn = new ArrayList<>(n.dependsOn);
            state.nodes.put(n.id, ns);
        }
        ArtifactStore store = new ArtifactStore(runDir, clock);
        AuditLog audit = new AuditLog(runDir, clock, runId, state.workflowId, () -> state.requirementVersion);
        Orchestrator o = new Orchestrator(state, runDir, graph, scenario, store, audit, ws, agents, llm, build, clock);

        ObjectNode source = Json.object().put("version", 1).put("text", scenario.requirementText());
        source.putArray("clarifications");
        source.putArray("amendments");
        Artifact src = store.put("requirement_source", source, "human:" + scenario.id);

        ObjectNode started = Json.object().put("scenario", scenario.id).put("scenarioType", scenario.type)
                .put("mode", config.mode()).put("decisions", config.decisionsMode())
                .put("baselineCommit", state.baselineCommit).put("requirement", src.ref());
        if (config.fault() != null) {
            started.put("fault", config.fault());
        }
        audit.append("run_started", started);
        ObjectNode v = Json.object();
        v.set("waves", Json.MAPPER.valueToTree(validation.waves()));
        v.put("nodes", graph.nodes.size());
        audit.append("graph_validated", v);
        o.save();
        return o;
    }

    public static Orchestrator resume(Path runDir, GraphSpec graph, AgentRegistry agents, LlmClient llm,
            BuildRunner build, Clock clock) {
        RunState state = StateStore.load(runDir);
        Scenario scenario = Scenario.load(Path.of(state.scenarioDir));
        ArtifactStore store = new ArtifactStore(runDir, clock);
        store.restore(state.artifacts);
        AuditLog audit = new AuditLog(runDir, clock, state.runId, state.workflowId, () -> state.requirementVersion);
        Workspace ws = Workspace.open(runDir.resolve("workspace"));
        Orchestrator o = new Orchestrator(state, runDir, graph, scenario, store, audit, ws, agents, llm, build, clock);
        for (NodeState ns : state.nodes.values()) {
            if (ns.status == NodeStatus.RUNNING) {
                ns.status = NodeStatus.PENDING; // interrupted mid-flight: run it again
                o.nextReason.put(ns.id, "resume");
            }
        }
        if (state.status == RunStatus.PAUSED) {
            state.status = RunStatus.RUNNING;
        }
        audit.append("run_resumed", Json.object().put("from", "state.json"));
        return o;
    }

    public RunState state() {
        return state;
    }

    public Path runDir() {
        return runDir;
    }

    // ------------------------------------------------------------------ main loop

    public RunStatus run() {
        try {
            while (!state.status.terminal()) {
                replanCheck();
                resolveHumanWaits();
                if (state.status.terminal()) {
                    break;
                }
                startReadyNodes();
                if (running.isEmpty()) {
                    if (allDone()) {
                        complete();
                        break;
                    }
                    if (waitingOnHumans()) {
                        pause();
                        break;
                    }
                    if (!anyStartable()) {
                        safeStop("no node can run (deadlock)", null);
                        break;
                    }
                    continue;
                }
                awaitNext();
                save();
            }
        } finally {
            cancelRunning();
            executor.shutdownNow();
            save();
            writeReports();
        }
        return state.status;
    }

    private void startReadyNodes() {
        for (NodeSpec spec : state.graph.nodes) {
            NodeState ns = state.node(spec.id);
            if (!ns.status.runnable() || running.containsKey(spec.id) || !ready(spec)) {
                continue;
            }
            String reason = nextReason.getOrDefault(spec.id, ns.attempts == 0 ? "first" : "retry");
            nextReason.remove(spec.id);
            if (ns.appliedCommit != null) {
                rollbackNode(ns, reason);
            }
            ns.attempts++;
            if ("retry".equals(reason)) {
                ns.retryCount++;
            }
            state.totalAttempts++;
            ns.status = NodeStatus.RUNNING;
            ns.startedAt = clock.instant();
            if (ns.firstStartedAt == null) {
                ns.firstStartedAt = ns.startedAt;
            }
            boolean fallback = useFallback.remove(spec.id);
            ObjectNode data = Json.object().put("attempt", ns.attempts).put("reason", fallback ? "fallback" : reason);
            data.set("dependsOn", Json.MAPPER.valueToTree(spec.dependsOn));
            data.set("inputs", Json.MAPPER.valueToTree(store.hashes(spec.inputs)));
            if (ns.feedback != null) {
                data.put("feedback", truncate(ns.feedback, 600));
            }
            String agentName = fallback ? spec.fallback : spec.agent;
            if (fallback) {
                ns.degraded = true;
            }
            audit.append("node_started", spec.id, spec.taskId, agentName, data);
            log.accept("  > " + spec.id + " (attempt " + ns.attempts + ", " + (fallback ? "fallback" : reason) + ")");
            submit(spec, Phase.PROPOSE, null, agentName, ns.feedback);
        }
    }

    private boolean ready(NodeSpec spec) {
        for (String dep : spec.dependsOn) {
            if (state.node(dep).status != NodeStatus.SUCCEEDED) {
                return false;
            }
        }
        // Do not build on stale context: wait while anything upstream is being re-planned.
        for (String anc : ancestors(spec)) {
            NodeStatus s = state.node(anc).status;
            if (!s.done()) {
                return false;
            }
        }
        return true;
    }

    private Set<String> ancestors(NodeSpec spec) {
        Map<String, NodeSpec> byId = new LinkedHashMap<>();
        state.graph.nodes.forEach(n -> byId.put(n.id, n));
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(spec.dependsOn);
        while (!todo.isEmpty()) {
            String id = todo.pop();
            if (seen.add(id) && byId.containsKey(id)) {
                todo.addAll(byId.get(id).dependsOn);
            }
        }
        return seen;
    }

    private void submit(NodeSpec spec, Phase phase, Proposal proposal, String agentName, String feedback) {
        Instant deadline = clock.instant().plusSeconds(spec.timeoutSeconds);
        Future<Outcome> f = completions.submit(() -> execute(spec, phase, proposal, agentName, feedback));
        running.put(spec.id, new Running(f, deadline));
    }

    private void awaitNext() {
        Instant soonest = running.values().stream().map(Running::deadline).min(Instant::compareTo).orElseThrow();
        long waitMs = Math.max(1, Duration.between(clock.instant(), soonest).toMillis());
        Future<Outcome> done;
        try {
            done = completions.poll(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            safeStop("interrupted", null);
            return;
        }
        if (done == null) {
            expireTimedOut();
            return;
        }
        String nodeId = running.entrySet().stream().filter(e -> e.getValue().future() == done).map(Map.Entry::getKey)
                .findFirst().orElse(null);
        if (nodeId == null) {
            return; // a cancelled (timed out) execution finishing late
        }
        running.remove(nodeId);
        Outcome outcome;
        try {
            outcome = done.get();
        } catch (CancellationException e) {
            return;
        } catch (ExecutionException e) {
            outcome = new Failed(nodeId, Failure.of(FailureClass.AGENT_ERROR, "unexpected: " + e.getCause()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        switch (outcome) {
            case Succeeded s -> onSucceeded(s);
            case NeedsApproval n -> onNeedsApproval(n);
            case Failed f -> onFailed(f.nodeId(), f.failure());
        }
    }

    private void expireTimedOut() {
        Instant now = clock.instant();
        for (Map.Entry<String, Running> e : new ArrayList<>(running.entrySet())) {
            if (!now.isBefore(e.getValue().deadline())) {
                e.getValue().future().cancel(true); // interrupts the worker; a running build is killed
                running.remove(e.getKey());
                // Never block the coordinator on a worker that ignores the interrupt: if the lock does not
                // come free in time, stop the run safely instead of hanging.
                boolean locked;
                try {
                    locked = workspace.lock().tryLock(lockWaitSeconds, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    locked = false;
                }
                if (!locked) {
                    safeStop("node '" + e.getKey() + "' timed out and did not release the workspace within "
                            + lockWaitSeconds + "s", Failure.of(FailureClass.TIMEOUT, "workspace lock not released"));
                    return;
                }
                try {
                    workspace.discardUncommitted();
                } finally {
                    workspace.lock().unlock();
                }
                NodeSpec spec = spec(e.getKey());
                onFailed(e.getKey(), Failure.of(FailureClass.TIMEOUT,
                        "exceeded its " + spec.timeoutSeconds + "s timeout"));
            }
        }
    }

    // ------------------------------------------------------------------ node execution (worker threads)

    private Outcome execute(NodeSpec spec, Phase phase, Proposal approved, String agentName, String feedback) {
        NodeState ns = state.node(spec.id);
        try {
            AgentResult result;
            Map<String, String> inputs;
            PolicyReport report;
            Impact risk;
            if (phase == Phase.PROPOSE) {
                inputs = store.hashes(spec.inputs);
                for (String g : entryGates(spec)) {
                    GateResult r = gates.check(g, gateContext(spec, null, null));
                    auditGate(spec, "entry", r);
                    if (!r.passed()) {
                        return new Failed(spec.id, r.failure());
                    }
                }
                Agent agent = agents.get(agentName);
                AgentContext ctx = new AgentContext(spec, ns.attempts, feedback, store, workspace,
                        caller(spec, agentName), build, state, runDir);
                result = agent.run(ctx);
                audit.append("agent_completed", spec.id, spec.taskId, agentName, Json.object()
                        .put("summary", result.summary).put("edits", result.edits.size())
                        .put("declaredRisk", result.declaredRisk.name()).put("degraded", result.degraded));
                report = result.edits.isEmpty() ? null : policy.evaluate(spec.writes, result.edits, workspace);
                if (report != null) {
                    ObjectNode p = Json.object().put("risk", report.risk().name()).put("blocked", report.blocked());
                    p.set("findings", Json.MAPPER.valueToTree(report.findings()));
                    audit.append("policy_evaluated", spec.id, spec.taskId, agentName, p);
                    if (report.blocked()) {
                        return new Failed(spec.id, Failure.of(FailureClass.POLICY_BLOCKED,
                                "policy blocked the change: " + report.blocking(), report.signature(), List.of()));
                    }
                }
                risk = max(result.declaredRisk, report == null ? Impact.LOW : report.risk());
                boolean needsApproval = spec.approval == ApprovalPolicy.ALWAYS
                        || (spec.approval == ApprovalPolicy.ON_HIGH_RISK && risk == Impact.HIGH);
                if (result.edits.isEmpty()) {
                    // Nothing to apply: check exit gates now so a human only ever approves validated output.
                    Failure f = runExitGates(spec, result, report);
                    if (f != null) {
                        return new Failed(spec.id, f);
                    }
                }
                if (needsApproval) {
                    String why = spec.approval == ApprovalPolicy.ALWAYS ? "this stage always needs human sign-off"
                            : "change classified HIGH risk";
                    return new NeedsApproval(spec.id, result, inputs, report, risk, why);
                }
            } else {
                result = approved.result;
                inputs = approved.inputs;
                report = approved.policy;
                risk = approved.risk;
            }
            if (result.edits.isEmpty()) {
                return new Succeeded(spec.id, result, inputs, report, risk, List.of(), null);
            }
            workspace.lock().lock();
            try {
                List<String> changed = workspace.apply(result.edits);
                Failure f = runExitGates(spec, result, report);
                if (f != null) {
                    workspace.discardUncommitted();
                    audit.append("rollback", spec.id, spec.taskId, agentName, Json.object()
                            .put("scope", "attempt").put("reason", "exit gate failed; uncommitted edits discarded"));
                    return new Failed(spec.id, f);
                }
                String commit = workspace.commit(spec.id + " attempt " + ns.attempts + ": " + result.summary);
                audit.append("checkpoint", spec.id, spec.taskId, agentName, Json.object()
                        .put("commit", commit).put("files", String.join(",", changed)));
                return new Succeeded(spec.id, result, inputs, report, risk, changed, commit);
            } finally {
                workspace.lock().unlock();
            }
        } catch (AgentOutputException e) {
            return new Failed(spec.id, Failure.of(FailureClass.AGENT_OUTPUT_INVALID, e.getMessage()));
        } catch (PatchConflictException e) {
            return new Failed(spec.id, Failure.of(FailureClass.PATCH_CONFLICT, e.getMessage()));
        } catch (LlmException e) {
            FailureClass cls = switch (e.kind()) {
                case TRANSIENT -> FailureClass.AGENT_ERROR;
                case CONFIG -> FailureClass.LLM_CONFIG;
                case RECORDING_MISSING -> FailureClass.RECORDING_MISSING;
                case RECORDING_STALE -> FailureClass.RECORDING_STALE;
                case BUDGET -> FailureClass.BUDGET_EXHAUSTED;
            };
            return new Failed(spec.id, Failure.of(cls, e.getMessage()));
        } catch (com.agentic.orchestrator.build.MavenBuildRunner.BuildTimeoutException e) {
            return new Failed(spec.id, Failure.of(FailureClass.TIMEOUT, e.getMessage()));
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) {
                return new Failed(spec.id, Failure.of(FailureClass.TIMEOUT, "interrupted"));
            }
            return new Failed(spec.id, Failure.of(FailureClass.AGENT_ERROR,
                    e.getClass().getSimpleName() + ": " + e.getMessage()));
        }
    }

    private Failure runExitGates(NodeSpec spec, AgentResult result, PolicyReport report) {
        for (String g : spec.exitGates) {
            GateResult r = gates.check(g, gateContext(spec, result, report));
            auditGate(spec, "exit", r);
            if (!r.passed()) {
                return r.failure();
            }
        }
        return null;
    }

    private List<String> entryGates(NodeSpec spec) {
        LinkedHashSet<String> all = new LinkedHashSet<>(List.of("inputs_available", "budget_available"));
        all.addAll(spec.entryGates);
        return new ArrayList<>(all);
    }

    private GateContext gateContext(NodeSpec spec, AgentResult pending, PolicyReport report) {
        return new GateContext(spec, pending, report, store, workspace, build, state, staticGraph, validator, runDir);
    }

    private void auditGate(NodeSpec spec, String kind, GateResult r) {
        audit.append(r.passed() ? "gate_passed" : "gate_failed", spec.id, spec.taskId, spec.agent,
                Json.object().put("gate", r.gate()).put("kind", kind).put("message", truncate(r.message(), 800)));
    }

    private LlmCaller caller(NodeSpec spec, String agentName) {
        return (system, prompt, maxTokens) -> {
            int total = llmCalls.incrementAndGet();
            if (total > staticGraph.budgets.maxLlmCalls) {
                throw new LlmException("LLM budget of " + staticGraph.budgets.maxLlmCalls + " calls exhausted", LlmException.Kind.BUDGET);
            }
            NodeState ns = state.node(spec.id);
            int index;
            synchronized (ns) {
                index = ++ns.llmCalls;
            }
            LlmResponse r = llm.complete(new LlmRequest(agentName, spec.id, index, system, prompt, maxTokens));
            ObjectNode d = Json.object().put("callIndex", index).put("mode", llm.mode()).put("source", r.source())
                    .put("provenance", r.provenance()).put("model", r.model()).put("promptSha256", r.promptSha256())
                    .put("promptCheck", r.promptCheck()).put("inputTokens", r.inputTokens())
                    .put("outputTokens", r.outputTokens()).put("latencyMillis", r.latencyMillis());
            audit.append("llm_call", spec.id, spec.taskId, agentName, d);
            return r;
        };
    }

    // ------------------------------------------------------------------ outcomes (coordinator thread)

    private void onSucceeded(Succeeded s) {
        NodeSpec spec = spec(s.nodeId());
        NodeState ns = state.node(s.nodeId());
        List<String> refs = new ArrayList<>();
        for (Map.Entry<String, JsonNode> a : s.result().artifacts.entrySet()) {
            refs.add(store.put(a.getKey(), a.getValue(), spec.id).ref());
        }
        ns.inputRefs = new LinkedHashMap<>(s.inputs());
        ns.outputRefs = refs;
        ns.appliedCommit = s.commit();
        ns.changedFiles = new ArrayList<>(s.changed());
        ns.degraded = s.result().degraded;
        ns.status = NodeStatus.SUCCEEDED;
        ns.finishedAt = clock.instant();
        ns.feedback = null;
        for (AgentResult.Decision d : s.result().decisions) {
            ObjectNode dd = Json.object().put("decision", d.decision()).put("rationale", d.rationale());
            dd.set("alternatives", Json.MAPPER.valueToTree(d.alternatives()));
            dd.set("basedOn", Json.MAPPER.valueToTree(s.inputs()));
            dd.set("produced", Json.MAPPER.valueToTree(refs));
            audit.append("decision", spec.id, spec.taskId, spec.agent, dd);
            ns.decisions.add(d.decision());
        }
        ObjectNode data = Json.object().put("attempt", ns.attempts).put("summary", s.result().summary)
                .put("risk", s.risk().name()).put("degraded", ns.degraded);
        data.set("outputs", Json.MAPPER.valueToTree(refs));
        if (s.commit() != null) {
            data.put("commit", s.commit());
            data.set("changedFiles", Json.MAPPER.valueToTree(s.changed()));
        }
        audit.append("node_succeeded", spec.id, spec.taskId, ns.degraded ? spec.fallback : spec.agent, data);
        log.accept("  ✓ " + spec.id + ": " + s.result().summary);

        if ("architecture".equals(spec.agent)) {
            expandTasks();
        }
        if ("release-readiness".equals(spec.agent)) {
            finalizeRelease();
        }
        applyAmendments();
    }

    private void onNeedsApproval(NeedsApproval n) {
        NodeSpec spec = spec(n.nodeId());
        NodeState ns = state.node(n.nodeId());
        Proposal p = new Proposal();
        p.result = n.result();
        p.inputs = n.inputs();
        p.policy = n.policy();
        p.risk = n.risk();
        String proposalHash = Json.hash(Map.of("artifacts", n.result().artifacts, "edits", n.result().edits));
        store.put("proposal:" + spec.id, Json.MAPPER.valueToTree(p), spec.id);
        ApprovalRecord.Kind kind = "release-readiness".equals(spec.agent) ? ApprovalRecord.Kind.RELEASE
                : ApprovalRecord.Kind.CHANGE_APPROVAL;

        for (ApprovalRecord a : state.approvals) {
            if (!a.nodeId.equals(spec.id) || a.kind != kind) {
                continue;
            }
            if (a.status == ApprovalRecord.Status.APPROVED && proposalHash.equals(a.boundHashes.get("proposal"))) {
                ns.approvalId = a.id;
                ns.approvalStatus = "APPROVED";
                audit.append("approval_reused", spec.id, Json.object().put("approvalId", a.id)
                        .put("reason", "re-run produced exactly the approved proposal"));
                applyApproved(spec, p);
                return;
            }
            if (a.status == ApprovalRecord.Status.APPROVED || a.status == ApprovalRecord.Status.PENDING) {
                a.status = ApprovalRecord.Status.STALE;
                audit.append("approval_stale", spec.id, Json.object().put("approvalId", a.id)
                        .put("approvedHash", a.boundHashes.get("proposal")).put("newHash", proposalHash)
                        .put("reason", "the content that was approved has changed"));
            }
        }
        ApprovalRecord rec = new ApprovalRecord();
        rec.id = "APR-" + (++state.approvalSeq);
        rec.nodeId = spec.id;
        rec.kind = kind;
        rec.reason = n.why();
        // The stage's own impact counts too: a release is high impact even when its content is not.
        rec.riskLevel = (spec.impact != null && spec.impact.atLeast(n.risk()) ? spec.impact : n.risk()).name();
        rec.requestedAt = clock.instant();
        rec.boundHashes.put("proposal", proposalHash);
        rec.boundHashes.putAll(n.inputs());
        if (kind == ApprovalRecord.Kind.RELEASE) {
            rec.boundHashes.put("workspaceHead", workspace.head());
        }
        state.approvals.add(rec);
        ns.approvalId = rec.id;
        ns.approvalStatus = "REQUIRED";
        ns.status = NodeStatus.AWAITING_APPROVAL;
        ObjectNode d = Json.object().put("approvalId", rec.id).put("kind", kind.name()).put("risk", rec.riskLevel)
                .put("reason", rec.reason).put("proposalHash", proposalHash);
        if (n.policy() != null) {
            d.set("findings", Json.MAPPER.valueToTree(n.policy().findings()));
        }
        audit.append("approval_requested", spec.id, spec.taskId, spec.agent, d);
        log.accept("  ? " + spec.id + " needs " + kind + " (" + rec.id + ", risk " + rec.riskLevel + ")");
    }

    private void applyApproved(NodeSpec spec, Proposal p) {
        NodeState ns = state.node(spec.id);
        ns.status = NodeStatus.RUNNING;
        audit.append("apply_started", spec.id, spec.taskId, spec.agent,
                Json.object().put("approvalId", ns.approvalId).put("edits", p.result.edits.size()));
        submit(spec, Phase.APPLY, p, spec.agent, null);
    }

    private void onFailed(String nodeId, Failure failure) {
        NodeSpec spec = spec(nodeId);
        NodeState ns = state.node(nodeId);
        ns.status = NodeStatus.FAILED;
        ns.lastFailureClass = failure.failureClass().name();
        ns.lastFailure = truncate(failure.message(), 2000);
        ns.finishedAt = clock.instant();
        state.failureSignatures.merge(failure.signature(), 1, Integer::sum);
        ObjectNode d = Json.object().put("class", failure.failureClass().name())
                .put("message", truncate(failure.message(), 1500)).put("signature", truncate(failure.signature(), 400))
                .put("attempt", ns.attempts);
        d.set("ownerHints", Json.MAPPER.valueToTree(failure.ownerHints()));
        audit.append("node_failed", spec.id, spec.taskId, spec.agent, d);
        log.accept("  ✗ " + spec.id + ": " + failure.failureClass() + " " + truncate(failure.message().replace("\n", " | "), 300));

        RouteDecision decision = router.route(failure, spec, ns, state, state.graph);
        ObjectNode rd = Json.object().put("action", decision.action().name()).put("rule", decision.rule())
                .put("reason", decision.reason());
        rd.set("targets", Json.MAPPER.valueToTree(decision.targets()));
        audit.append("route_decision", spec.id, spec.taskId, spec.agent, rd);
        log.accept("    -> " + decision.action() + " " + decision.targets() + " (" + decision.rule() + ")");

        switch (decision.action()) {
            case RETRY_SAME -> {
                ns.status = NodeStatus.PENDING;
                ns.feedback = failure.message();
                nextReason.put(nodeId, "retry");
            }
            case FALLBACK -> {
                ns.status = NodeStatus.PENDING;
                ns.feedback = failure.message();
                useFallback.add(nodeId);
                audit.append("fallback_selected", spec.id, Json.object().put("fallback", spec.fallback));
            }
            case ROUTE_BACK -> {
                state.routeBacks++;
                for (String target : decision.targets()) {
                    NodeState t = state.node(target);
                    t.status = NodeStatus.PENDING;
                    t.feedback = "Downstream stage '" + nodeId + "' failed (" + failure.failureClass() + "):\n"
                            + failure.message();
                    nextReason.put(target, "route_back");
                }
                revertRoutedBackWork(decision.targets());
                ns.status = NodeStatus.PENDING;
                ns.feedback = null;
                nextReason.put(nodeId, "rerun");
            }
            case ESCALATE_HUMAN -> requestClarification(spec, ns, failure);
            case SAFE_STOP -> safeStop(decision.reason(), failure);
        }
    }

    private void requestClarification(NodeSpec spec, NodeState ns, Failure failure) {
        ApprovalRecord rec = new ApprovalRecord();
        rec.id = "APR-" + (++state.approvalSeq);
        rec.nodeId = spec.id;
        rec.kind = ApprovalRecord.Kind.CLARIFICATION;
        rec.reason = failure.message();
        rec.requestedAt = clock.instant();
        rec.questions = new ArrayList<>();
        for (JsonNode q : failure.details()) {
            if (q.path("blocking").asBoolean()) {
                StringBuilder text = new StringBuilder(q.path("id").asText()).append(": ").append(q.path("question").asText());
                if (q.path("options").size() > 0) {
                    text.append(" Options: ").append(q.path("options").toString());
                }
                rec.questions.add(text.toString());
            }
        }
        rec.boundHashes.put("requirement_source", store.hash("requirement_source").orElse(""));
        state.approvals.add(rec);
        ns.approvalId = rec.id;
        ns.status = NodeStatus.AWAITING_HUMAN;
        ObjectNode d = Json.object().put("approvalId", rec.id).put("kind", rec.kind.name()).put("reason", rec.reason);
        d.set("questions", Json.MAPPER.valueToTree(rec.questions));
        audit.append("approval_requested", spec.id, spec.taskId, spec.agent, d);
        log.accept("  ? " + spec.id + " needs clarification (" + rec.id + ")");
    }

    // ------------------------------------------------------------------ humans

    private void resolveHumanWaits() {
        for (NodeState ns : new ArrayList<>(state.nodes.values())) {
            if (ns.status != NodeStatus.AWAITING_APPROVAL && ns.status != NodeStatus.AWAITING_HUMAN) {
                continue;
            }
            ApprovalRecord rec = state.approval(ns.approvalId);
            if (rec.status == ApprovalRecord.Status.PENDING && "scripted".equals(state.decisionsMode)) {
                applyScriptedDecision(rec);
            }
            NodeSpec spec = spec(ns.id);
            switch (rec.status) {
                case APPROVED -> {
                    ns.approvalStatus = "APPROVED";
                    Proposal p = Json.MAPPER.convertValue(store.require("proposal:" + ns.id), Proposal.class);
                    applyApproved(spec, p);
                }
                case REJECTED -> {
                    ns.approvalStatus = "REJECTED";
                    onFailed(ns.id, Failure.of(FailureClass.APPROVAL_REJECTED,
                            "rejected by " + rec.decidedBy + ": " + rec.comment, "rejected:" + rec.id, List.of()));
                }
                case ANSWERED -> applyClarification(ns, rec);
                default -> {
                    // still waiting
                }
            }
        }
    }

    private void applyScriptedDecision(ApprovalRecord rec) {
        String key = rec.nodeId + "|" + rec.kind;
        int consumed = state.consumedDecisions.getOrDefault(key, 0);
        List<Scenario.Entry> matching = decisions.decisions.stream()
                .filter(e -> e.matches(rec.nodeId, rec.kind.name(), state.fault)).toList();
        if (consumed >= matching.size()) {
            return; // nothing scripted for this checkpoint: the run will pause for a real human
        }
        Scenario.Entry e = matching.get(consumed);
        state.consumedDecisions.put(key, consumed + 1);
        rec.decidedBy = e.by;
        rec.comment = e.comment;
        rec.source = "scripted:" + scenario.decisionsFile;
        rec.decidedAt = clock.instant();
        if (rec.kind == ApprovalRecord.Kind.CLARIFICATION) {
            rec.answers = e.answers;
            rec.status = ApprovalRecord.Status.ANSWERED;
        } else {
            rec.status = "REJECT".equalsIgnoreCase(e.decision) ? ApprovalRecord.Status.REJECTED
                    : ApprovalRecord.Status.APPROVED;
        }
        recordDecision(audit, rec);
    }

    /** Shared by scripted decisions and the CLI, so both leave the same audit trail. */
    public static void recordDecision(AuditLog audit, ApprovalRecord rec) {
        ObjectNode d = Json.object().put("approvalId", rec.id).put("kind", rec.kind.name())
                .put("decision", rec.status.name()).put("by", rec.decidedBy).put("source", rec.source);
        if (rec.comment != null) {
            d.put("comment", rec.comment);
        }
        if (rec.answers != null) {
            d.set("answers", Json.MAPPER.valueToTree(rec.answers));
        }
        audit.append("approval_decided", rec.nodeId, d);
    }

    private void applyClarification(NodeState ns, ApprovalRecord rec) {
        ObjectNode source = store.require("requirement_source").deepCopy();
        ArrayNode clar = (ArrayNode) source.withArray("clarifications");
        rec.answers.forEach((q, a) -> clar.addObject().put("question", q).put("answer", a).put("by", rec.decidedBy));
        bumpRequirement(source, "clarification " + rec.id);
        ns.status = NodeStatus.PENDING;
        ns.feedback = null;
        nextReason.put(ns.id, "replan");
        rec.status = ApprovalRecord.Status.ANSWERED;
        ns.approvalStatus = "NOT_REQUIRED";
        ns.approvalId = null;
    }

    private void applyAmendments() {
        for (int i = 0; i < decisions.amendments.size(); i++) {
            Scenario.Amendment a = decisions.amendments.get(i);
            String key = "amendment-" + i;
            if (state.appliedAmendments.contains(key) || (a.fault != null && !a.fault.equals(state.fault))) {
                continue;
            }
            List<NodeSpec> targets = state.graph.nodes.stream()
                    .filter(n -> n.id.equals(a.afterNode) || n.id.startsWith(a.afterNode + ":")).toList();
            boolean reached = !targets.isEmpty()
                    && targets.stream().allMatch(n -> state.node(n.id).status == NodeStatus.SUCCEEDED);
            if (!reached) {
                continue;
            }
            ObjectNode source = store.require("requirement_source").deepCopy();
            source.withArray("amendments").addObject().put("text", a.text).put("by", a.by);
            state.appliedAmendments.add(key);
            bumpRequirement(source, "amendment by " + a.by);
            log.accept("  ! requirement amended by " + a.by + " (now v" + state.requirementVersion + ")");
        }
    }

    private void bumpRequirement(ObjectNode source, String why) {
        state.requirementVersion++;
        source.put("version", state.requirementVersion);
        Artifact a = store.put("requirement_source", source, "human");
        audit.append("requirement_changed", null, Json.object().put("version", state.requirementVersion)
                .put("artifact", a.ref()).put("reason", why));
    }

    // ------------------------------------------------------------------ re-planning and expansion

    /** A succeeded node whose inputs changed is invalidated; nodes whose inputs did not change are kept. */
    private void replanCheck() {
        for (NodeSpec spec : state.graph.nodes) {
            NodeState ns = state.node(spec.id);
            if (ns.status != NodeStatus.SUCCEEDED || running.containsKey(spec.id)) {
                continue;
            }
            Map<String, String> current = store.hashes(spec.inputs);
            if (!current.equals(ns.inputRefs)) {
                List<String> changed = new ArrayList<>();
                Set<String> keys = new LinkedHashSet<>(current.keySet());
                keys.addAll(ns.inputRefs.keySet());
                for (String k : keys) {
                    if (!Objects.equals(current.get(k), ns.inputRefs.get(k))) {
                        changed.add(k);
                    }
                }
                ns.status = NodeStatus.INVALIDATED;
                nextReason.put(spec.id, "replan");
                ObjectNode d = Json.object();
                d.set("changedInputs", Json.MAPPER.valueToTree(changed));
                audit.append("node_invalidated", spec.id, spec.taskId, spec.agent, d);
                log.accept("  ~ " + spec.id + " invalidated by changed " + changed);
            }
        }
    }

    private void expandTasks() {
        JsonNode plan = store.require("task_plan");
        JsonNode design = store.require("design");
        JsonNode requirements = store.require("requirements");
        for (JsonNode task : plan.path("tasks")) {
            String id = task.path("id").asText();
            ObjectNode slice = Json.object();
            slice.set("task", task);
            for (JsonNode d : design.path("tasks")) {
                if (id.equals(d.path("id").asText())) {
                    slice.set("design", d);
                }
            }
            // Embed the criteria text this task owns, so the slice changes exactly when its scope does.
            ArrayNode acs = slice.putArray("acceptanceCriteria");
            Set<String> owned = new HashSet<>();
            task.path("acceptanceCriteria").forEach(a -> owned.add(a.asText()));
            requirements.path("acceptanceCriteria").forEach(a -> {
                if (owned.contains(a.path("id").asText())) {
                    acs.add(a);
                }
            });
            ArrayNode constraints = slice.putArray("constraints");
            requirements.path("nonFunctional").forEach(constraints::add);
            store.put("task:" + id, slice, "design");
        }
        GraphSpec expanded = TaskExpander.expand(staticGraph, plan);
        GraphValidator.Result r = validator.validate(expanded);
        if (!r.valid()) {
            safeStop("expanded task graph is invalid: " + r.errors(), null);
            return;
        }
        NodeSpec template = TaskExpander.template(staticGraph);
        Set<String> newIds = new HashSet<>();
        for (NodeSpec n : expanded.nodes) {
            newIds.add(n.id);
            if (!state.nodes.containsKey(n.id)) {
                NodeState ns = new NodeState();
                ns.id = n.id;
                ns.taskId = n.taskId;
                ns.agent = n.agent;
                ns.dependsOn = new ArrayList<>(n.dependsOn);
                state.nodes.put(n.id, ns);
            } else {
                state.node(n.id).dependsOn = new ArrayList<>(n.dependsOn);
            }
        }
        for (NodeState ns : state.nodes.values()) {
            boolean expandedAway = ns.id.equals(template.id) || (ns.taskId != null && !newIds.contains(ns.id));
            if (expandedAway && ns.status != NodeStatus.SKIPPED) {
                if (ns.appliedCommit != null) {
                    rollbackNode(ns, "task removed by re-plan");
                }
                ns.status = NodeStatus.SKIPPED;
                ns.decisions.add(ns.id.equals(template.id) ? "expanded into per-task nodes" : "task removed by re-plan");
                audit.append("node_skipped", ns.id, Json.object().put("reason",
                        ns.id.equals(template.id) ? "template expanded into task nodes" : "task no longer in plan"));
            }
        }
        state.graph = expanded;
        ObjectNode d = Json.object();
        d.set("tasks", Json.MAPPER.valueToTree(expanded.nodes.stream().filter(n -> n.taskId != null)
                .map(n -> n.id + " <- " + n.dependsOn).toList()));
        d.set("waves", Json.MAPPER.valueToTree(r.waves()));
        audit.append("graph_expanded", "design", d);
    }

    /** Maps failure hints (files, acceptance criteria) to the code task nodes that own them. */
    private Set<String> resolveOwners(List<String> hints) {
        Set<String> owners = new LinkedHashSet<>();
        for (NodeSpec n : state.graph.nodes) {
            if (n.taskId == null) {
                continue;
            }
            JsonNode slice = store.content("task:" + n.taskId).orElse(null);
            if (slice == null) {
                continue;
            }
            for (String hint : hints) {
                if (hint.startsWith("file:")) {
                    String file = hint.substring(5);
                    for (JsonNode f : slice.path("design").path("files")) {
                        if (file.equals(f.path("path").asText())) {
                            owners.add(n.id);
                        }
                    }
                    if (state.node(n.id).changedFiles.contains(file)) {
                        owners.add(n.id);
                    }
                } else if (hint.startsWith("ac:")) {
                    for (JsonNode ac : slice.path("task").path("acceptanceCriteria")) {
                        if (hint.substring(3).equals(ac.asText())) {
                            owners.add(n.id);
                        }
                    }
                }
            }
        }
        return owners;
    }

    // ------------------------------------------------------------------ rollback, stop, completion

    /**
     * Reverts, at once and newest first, the commits of every route-back target and of every node
     * built on top of one. Reverting lazily (when each node restarts) left the workspace
     * inconsistent: in a live run T1 was reverted while T2, which depends on T1 and was still
     * waiting, kept its commit, so an unrelated task (T3) failed its compile gate on T2's code and
     * was blamed for it. Dependents re-run because the code they were written against changed.
     */
    private void revertRoutedBackWork(List<String> targets) {
        java.util.Set<String> affected = new java.util.LinkedHashSet<>(targets);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (NodeSpec n : state.graph.nodes) {
                if (!affected.contains(n.id) && n.dependsOn.stream().anyMatch(affected::contains)
                        && n.id.startsWith("code_generation:") && state.node(n.id).appliedCommit != null) {
                    affected.add(n.id);
                    NodeState d = state.node(n.id);
                    d.status = NodeStatus.PENDING;
                    d.feedback = "A task this one depends on is being reworked; re-apply this task on top of it.";
                    nextReason.put(n.id, "route_back");
                    grew = true;
                }
            }
        }
        affected.stream().map(state::node)
                .filter(n -> n.appliedCommit != null)
                .sorted(java.util.Comparator.comparing((NodeState n) -> n.finishedAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())).reversed())
                .forEach(n -> rollbackNode(n, "route_back"));
    }

    private void rollbackNode(NodeState ns, String reason) {
        workspace.lock().lock();
        try {
            String revert = workspace.revert(ns.appliedCommit, "rollback " + ns.id + " (" + reason + ")");
            audit.append("rollback", ns.id, ns.taskId, ns.agent, Json.object().put("scope", "node")
                    .put("reverted", ns.appliedCommit).put("revertCommit", revert).put("reason", reason));
            log.accept("  ↶ rolled back " + ns.id + " (" + reason + ")");
            ns.appliedCommit = null;
        } catch (PatchConflictException e) {
            safeStop("rollback of " + ns.id + " failed: " + e.getMessage(), null);
        } finally {
            workspace.lock().unlock();
        }
    }

    private void safeStop(String reason, Failure failure) {
        if (state.status.terminal()) {
            return;
        }
        cancelRunning();
        String tag = "failed-" + state.runId;
        boolean locked;
        try {
            locked = workspace.lock().tryLock(lockWaitSeconds, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            locked = false;
        }
        if (locked) {
            try {
                workspace.commit("state at safe stop");
                workspace.tag(tag);
                workspace.resetHard(state.baselineCommit);
            } finally {
                workspace.lock().unlock();
            }
            audit.append("rollback", null, Json.object().put("scope", "run").put("to", state.baselineCommit)
                    .put("preservedAs", tag).put("reason", "safe stop"));
        } else {
            // A stuck worker still holds the workspace. The run stops anyway; the workspace is left as is
            // (it is an isolated copy, never the source tree) and the audit says so.
            tag = "(not tagged: workspace still locked)";
            audit.append("rollback_skipped", null, Json.object().put("reason", "workspace lock not released"));
        }
        state.status = RunStatus.SAFE_STOPPED;
        state.stopReason = reason;
        state.finishedAt = clock.instant();
        ObjectNode d = Json.object().put("reason", reason).put("preservedAs", tag);
        if (failure != null) {
            d.put("failureClass", failure.failureClass().name());
        }
        audit.append("safe_stop", null, d);
        log.accept("  ■ SAFE STOP: " + reason + " (workspace reset to baseline, failed state kept as tag " + tag + ")");
    }

    private void finalizeRelease() {
        String tag = "release-" + state.runId;
        workspace.tag(tag);
        state.releaseTag = tag;
        String patch = workspace.diff(state.baselineCommit, "HEAD");
        Json.writeAtomic(runDir.resolve("release.patch"), patch + "\n");
        audit.append("release_tagged", "release_readiness", Json.object().put("tag", tag)
                .put("patch", "release.patch").put("patchSha256", Json.sha256(patch)));
    }

    private void complete() {
        state.status = RunStatus.COMPLETED;
        state.finishedAt = clock.instant();
        audit.append("run_completed", Json.object().put("releaseTag", state.releaseTag)
                .put("requirementVersion", state.requirementVersion));
        log.accept("  ★ run completed; release tag " + state.releaseTag);
    }

    private void pause() {
        state.status = RunStatus.PAUSED;
        List<String> waiting = state.approvals.stream().filter(a -> a.status == ApprovalRecord.Status.PENDING)
                .map(a -> a.id + " (" + a.kind + " for " + a.nodeId + ")").toList();
        ObjectNode d = Json.object();
        d.set("waitingOn", Json.MAPPER.valueToTree(waiting));
        audit.append("run_paused", d);
        log.accept("  ‖ paused, waiting on " + waiting);
    }

    private void cancelRunning() {
        running.values().forEach(r -> r.future().cancel(true));
        running.clear();
    }

    private boolean allDone() {
        return state.graph.nodes.stream().allMatch(n -> state.node(n.id).status.done());
    }

    private boolean waitingOnHumans() {
        return state.nodes.values().stream()
                .anyMatch(n -> n.status == NodeStatus.AWAITING_APPROVAL || n.status == NodeStatus.AWAITING_HUMAN);
    }

    private boolean anyStartable() {
        return state.graph.nodes.stream().anyMatch(n -> state.node(n.id).status.runnable() && ready(n));
    }

    private NodeSpec spec(String id) {
        return state.graph.node(id).orElseGet(() -> staticGraph.node(id).orElse(null));
    }

    private void save() {
        state.llmCalls = llmCalls.get();
        state.artifacts = store.all();
        StateStore.save(runDir, state);
    }

    private void writeReports() {
        RunMetrics m = MetricsCalculator.fromRunDir(runDir);
        Json.writePretty(runDir.resolve("metrics.json"), m);
        Json.writeAtomic(runDir.resolve("report.md"), RunReport.render(state, m, store));
    }

    private static Impact max(Impact a, Impact b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return truncate(nl < 0 ? s : s.substring(0, nl), 160);
    }
}
