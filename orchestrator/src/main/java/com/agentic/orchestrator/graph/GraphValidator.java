package com.agentic.orchestrator.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rejects a graph before anything runs. The same validator checks the static SDLC graph and
 * the graph after the planner's tasks are expanded into it, so a bad plan can never execute.
 */
public class GraphValidator {

    private final Set<String> knownAgents;
    private final Set<String> knownGates;

    public GraphValidator(Set<String> knownAgents, Set<String> knownGates) {
        this.knownAgents = knownAgents;
        this.knownGates = knownGates;
    }

    public record Result(List<String> errors, List<List<String>> waves) {
        public boolean valid() {
            return errors.isEmpty();
        }
    }

    public Result validate(GraphSpec graph) {
        List<String> errors = new ArrayList<>();
        Map<String, NodeSpec> byId = new LinkedHashMap<>();
        if (graph.workflow == null || graph.workflow.isBlank()) {
            errors.add("graph has no workflow name");
        }
        if (graph.nodes.isEmpty()) {
            errors.add("graph has no nodes");
        }
        for (NodeSpec node : graph.nodes) {
            if (node.id == null || node.id.isBlank()) {
                errors.add("a node has no id");
                continue;
            }
            if (byId.put(node.id, node) != null) {
                errors.add("duplicate node id '" + node.id + "'");
            }
        }
        for (NodeSpec node : byId.values()) {
            if (node.agent == null || !knownAgents.contains(node.agent)) {
                errors.add("node '" + node.id + "' uses unknown agent '" + node.agent + "'");
            }
            for (String dep : node.dependsOn) {
                if (dep.equals(node.id)) {
                    errors.add("node '" + node.id + "' depends on itself");
                } else if (!byId.containsKey(dep)) {
                    errors.add("node '" + node.id + "' depends on missing node '" + dep + "'");
                }
            }
            for (String gate : concat(node.entryGates, node.exitGates)) {
                if (!knownGates.contains(gate)) {
                    errors.add("node '" + node.id + "' uses unknown gate '" + gate + "'");
                }
            }
            if (node.impact == Impact.HIGH && node.approval == ApprovalPolicy.NONE) {
                errors.add("node '" + node.id + "' is HIGH impact but has no human approval");
            }
            if (node.maxAttempts < 1 || node.maxAttempts > 5) {
                errors.add("node '" + node.id + "' maxAttempts must be between 1 and 5");
            }
            if (node.timeoutSeconds < 1 || node.timeoutSeconds > 3600) {
                errors.add("node '" + node.id + "' timeoutSeconds must be between 1 and 3600");
            }
            if (node.fallback != null && !knownAgents.contains(node.fallback)) {
                errors.add("node '" + node.id + "' has unknown fallback '" + node.fallback + "'");
            }
        }
        List<List<String>> waves = waves(byId, errors);
        if (errors.isEmpty()) {
            checkInputsProduced(graph, byId, errors);
        }
        return new Result(errors, waves);
    }

    /** Kahn's algorithm by levels: each wave can run in parallel once the previous one is done. */
    private List<List<String>> waves(Map<String, NodeSpec> byId, List<String> errors) {
        Map<String, Integer> indegree = new HashMap<>();
        Map<String, List<String>> dependents = new HashMap<>();
        for (NodeSpec n : byId.values()) {
            indegree.putIfAbsent(n.id, 0);
            for (String dep : n.dependsOn) {
                if (byId.containsKey(dep) && !dep.equals(n.id)) {
                    indegree.merge(n.id, 1, Integer::sum);
                    dependents.computeIfAbsent(dep, k -> new ArrayList<>()).add(n.id);
                }
            }
        }
        List<List<String>> waves = new ArrayList<>();
        List<String> current = new ArrayList<>(byId.keySet().stream().filter(id -> indegree.get(id) == 0).toList());
        int seen = 0;
        while (!current.isEmpty()) {
            waves.add(current);
            seen += current.size();
            List<String> next = new ArrayList<>();
            for (String id : current) {
                for (String d : dependents.getOrDefault(id, List.of())) {
                    if (indegree.merge(d, -1, Integer::sum) == 0) {
                        next.add(d);
                    }
                }
            }
            current = next;
        }
        if (seen < byId.size()) {
            List<String> cyclic = byId.keySet().stream().filter(id -> indegree.get(id) > 0).sorted().toList();
            errors.add("graph has a cycle through " + cyclic);
        }
        return waves;
    }

    /** Every input a node reads must be a seed artifact or an output of one of its ancestors. */
    private void checkInputsProduced(GraphSpec graph, Map<String, NodeSpec> byId, List<String> errors) {
        for (NodeSpec node : byId.values()) {
            Set<String> available = new HashSet<>(graph.seedArtifacts);
            for (String ancestor : ancestors(node, byId)) {
                available.addAll(byId.get(ancestor).outputs);
            }
            for (String input : node.inputs) {
                boolean wildcard = input.endsWith("*");
                boolean ok = wildcard
                        ? available.stream().anyMatch(a -> a.startsWith(input.substring(0, input.length() - 1)))
                        : available.contains(input);
                if (!ok && !(wildcard && hasExpandableAncestor(node, byId))) {
                    errors.add("node '" + node.id + "' reads '" + input + "' which no upstream node produces");
                }
            }
        }
    }

    private boolean hasExpandableAncestor(NodeSpec node, Map<String, NodeSpec> byId) {
        return ancestors(node, byId).stream().anyMatch(a -> byId.get(a).expandPerTask);
    }

    static Set<String> ancestors(NodeSpec node, Map<String, NodeSpec> byId) {
        Set<String> seen = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>(node.dependsOn);
        while (!todo.isEmpty()) {
            String id = todo.pop();
            if (seen.add(id) && byId.containsKey(id)) {
                todo.addAll(byId.get(id).dependsOn);
            }
        }
        return seen;
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }
}
