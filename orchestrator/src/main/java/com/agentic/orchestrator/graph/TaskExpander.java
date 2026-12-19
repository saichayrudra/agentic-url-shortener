package com.agentic.orchestrator.graph;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns the planner's tasks into graph nodes: the template node marked {@code expandPerTask}
 * becomes one node per task, wired by the tasks' own dependencies, and every node that
 * depended on the template now joins on all of them.
 */
public final class TaskExpander {

    private TaskExpander() {
    }

    public static String nodeId(NodeSpec template, String taskId) {
        return template.id + ":" + taskId;
    }

    public static NodeSpec template(GraphSpec staticGraph) {
        return staticGraph.nodes.stream().filter(n -> n.expandPerTask).findFirst()
                .orElseThrow(() -> new IllegalStateException("graph has no expandPerTask node"));
    }

    public static GraphSpec expand(GraphSpec staticGraph, JsonNode taskPlan) {
        GraphSpec out = staticGraph.copy();
        NodeSpec template = template(out);
        List<NodeSpec> taskNodes = new ArrayList<>();
        for (JsonNode task : taskPlan.path("tasks")) {
            String taskId = task.path("id").asText();
            NodeSpec n = template.copy();
            n.id = nodeId(template, taskId);
            n.expandPerTask = false;
            n.taskId = taskId;
            n.description = task.path("title").asText(template.description);
            // Only the task's own slice: a requirement change that does not touch this task keeps its work.
            n.inputs = new ArrayList<>(List.of("task:" + taskId));
            n.outputs = new ArrayList<>(List.of("code_changes:" + taskId));
            for (JsonNode dep : task.path("dependsOn")) {
                n.dependsOn.add(nodeId(template, dep.asText()));
            }
            taskNodes.add(n);
        }
        List<String> taskIds = taskNodes.stream().map(n -> n.id).toList();
        List<NodeSpec> nodes = new ArrayList<>();
        for (NodeSpec n : out.nodes) {
            if (n == template) {
                nodes.addAll(taskNodes);
                continue;
            }
            if (n.dependsOn.remove(template.id)) {
                n.dependsOn.addAll(taskIds);
            }
            nodes.add(n);
        }
        out.seedArtifacts = new ArrayList<>(out.seedArtifacts);
        for (JsonNode task : taskPlan.path("tasks")) {
            out.seedArtifacts.add("task:" + task.path("id").asText());
        }
        out.nodes = nodes;
        return out;
    }
}
