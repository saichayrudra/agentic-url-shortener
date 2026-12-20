package com.agentic.orchestrator.failure;

import com.agentic.orchestrator.failure.RouteDecision.Action;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.NodeSpec;
import com.agentic.orchestrator.state.NodeState;
import com.agentic.orchestrator.state.RunState;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Deterministic failure routing: a rule table, no model involved, so recovery behaviour is
 * predictable and auditable. Every decision names the rule that produced it.
 *
 * <pre>
 * budget exhausted (run attempts or route-backs)  -> SAFE_STOP
 * same rework failure (policy, compile, test,
 *   review) seen twice with the same signature    -> SAFE_STOP   (rework is not converging)
 * RECORDING_MISSING/STALE, LLM_CONFIG, BUDGET_EXHAUSTED -> SAFE_STOP (configuration, not transient)
 * CLARIFICATION_NEEDED                             -> ESCALATE_HUMAN
 * AGENT_OUTPUT_INVALID, AGENT_ERROR, TIMEOUT,
 *   GATE_FAILED, PATCH_CONFLICT, APPROVAL_REJECTED,
 *   POLICY_BLOCKED                                 -> RETRY_SAME while attempts remain,
 *                                                     then FALLBACK if defined, else SAFE_STOP
 * COMPILE_MAIN at a build/review node              -> ROUTE_BACK to the code task owning the file
 * COMPILE_TEST                                     -> ROUTE_BACK to the testing node
 * TEST_FAILURE                                     -> ROUTE_BACK to the code task(s) owning the failing criteria
 * REVIEW_BLOCKING                                  -> ROUTE_BACK to the owning code task(s)
 * </pre>
 */
public class FailureRouter {

    public static final int CONVERGENCE_LIMIT = 2;

    /** Maps owner hints (files, test ids, criteria) to code-task node ids; empty when unknown. */
    private final Function<List<String>, Set<String>> ownerResolver;

    public FailureRouter(Function<List<String>, Set<String>> ownerResolver) {
        this.ownerResolver = ownerResolver;
    }

    public RouteDecision route(Failure failure, NodeSpec node, NodeState nodeState, RunState run, GraphSpec graph) {
        GraphSpec.Budgets budgets = graph.budgets;
        if (run.totalAttempts >= budgets.maxTotalAttempts) {
            return RouteDecision.of(Action.SAFE_STOP, "budget.attempts",
                    "run used " + run.totalAttempts + " of " + budgets.maxTotalAttempts + " attempts");
        }
        int seen = run.failureSignatures.getOrDefault(failure.signature(), 0);
        boolean reworkClass = switch (failure.failureClass()) {
            case POLICY_BLOCKED, COMPILE_MAIN, COMPILE_TEST, TEST_FAILURE, REVIEW_BLOCKING -> true;
            default -> false;
        };
        if (reworkClass && seen >= CONVERGENCE_LIMIT) {
            return RouteDecision.of(Action.SAFE_STOP, "convergence",
                    "the same failure happened " + seen + " times; rework is not converging");
        }
        return switch (failure.failureClass()) {
            case RECORDING_MISSING, RECORDING_STALE, LLM_CONFIG, BUDGET_EXHAUSTED -> RouteDecision.of(Action.SAFE_STOP, "non-retryable",
                    failure.failureClass() + " cannot be fixed by retrying");
            case CLARIFICATION_NEEDED -> RouteDecision.of(Action.ESCALATE_HUMAN, "clarify",
                    "blocking open questions need a human answer");
            case AGENT_OUTPUT_INVALID, AGENT_ERROR, TIMEOUT, GATE_FAILED, PATCH_CONFLICT, APPROVAL_REJECTED,
                    POLICY_BLOCKED -> retryOrFallback(node, nodeState);
            case COMPILE_MAIN -> node.taskId != null
                    ? retryOrFallback(node, nodeState)
                    : routeBack(run, budgets, codeOwners(failure, graph), "compile.main",
                            "production code does not compile");
            case COMPILE_TEST -> node.agent.equals("testing")
                    ? retryOrFallback(node, nodeState)
                    : routeBack(run, budgets, nodesWithAgent(graph, "testing"), "compile.test",
                            "test code does not compile; the testing stage owns it");
            case TEST_FAILURE -> routeBack(run, budgets, codeOwners(failure, graph), "test.failure",
                    "tests fail; routing to the code that owns the failing acceptance criteria");
            case REVIEW_BLOCKING -> routeBack(run, budgets, codeOwners(failure, graph), "review.blocking",
                    "review found blocking issues in generated code");
        };
    }

    private RouteDecision retryOrFallback(NodeSpec node, NodeState ns) {
        if (ns.attempts < node.maxAttempts) {
            return RouteDecision.of(Action.RETRY_SAME, "retry",
                    "attempt " + ns.attempts + " of " + node.maxAttempts + " failed; retrying with feedback");
        }
        if (node.fallback != null && !ns.degraded) {
            return RouteDecision.of(Action.FALLBACK, "fallback",
                    "attempts exhausted; using deterministic fallback '" + node.fallback + "'");
        }
        return RouteDecision.of(Action.SAFE_STOP, "attempts.exhausted",
                "node '" + node.id + "' failed " + ns.attempts + " times and has no fallback");
    }

    private RouteDecision routeBack(RunState run, GraphSpec.Budgets budgets, List<String> targets, String rule,
            String reason) {
        if (run.routeBacks >= budgets.maxRouteBacks) {
            return RouteDecision.of(Action.SAFE_STOP, "budget.routebacks",
                    "route-back budget of " + budgets.maxRouteBacks + " is used up");
        }
        if (targets.isEmpty()) {
            return RouteDecision.of(Action.SAFE_STOP, rule + ".no-owner", reason + ", but no owning node was found");
        }
        return new RouteDecision(Action.ROUTE_BACK, targets, rule, reason);
    }

    private List<String> codeOwners(Failure failure, GraphSpec graph) {
        Set<String> owners = new LinkedHashSet<>(ownerResolver.apply(failure.ownerHints()));
        if (owners.isEmpty()) {
            graph.nodes.stream().filter(n -> n.taskId != null).forEach(n -> owners.add(n.id));
        }
        return new ArrayList<>(owners);
    }

    private static List<String> nodesWithAgent(GraphSpec graph, String agent) {
        return graph.nodes.stream().filter(n -> agent.equals(n.agent)).map(n -> n.id).toList();
    }
}
