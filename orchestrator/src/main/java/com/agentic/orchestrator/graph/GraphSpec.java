package com.agentic.orchestrator.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** The SDLC workflow as data: nodes, dependencies, gates and run-wide budgets. */
public class GraphSpec {

    public String workflow;
    public int version = 1;
    public String description;
    /** Artifacts that exist before any node runs (supplied by the run itself). */
    public List<String> seedArtifacts = new ArrayList<>(List.of("requirement_source"));
    public Budgets budgets = new Budgets();
    public List<NodeSpec> nodes = new ArrayList<>();

    public static class Budgets {
        public int maxTotalAttempts = 40;
        public int maxRouteBacks = 4;
        public int maxLlmCalls = 60;
        public int maxTasks = 8;
    }

    public Optional<NodeSpec> node(String id) {
        return nodes.stream().filter(n -> n.id.equals(id)).findFirst();
    }

    public GraphSpec copy() {
        GraphSpec c = new GraphSpec();
        c.workflow = workflow;
        c.version = version;
        c.description = description;
        c.seedArtifacts = new ArrayList<>(seedArtifacts);
        c.budgets = budgets;
        c.nodes = new ArrayList<>(nodes.stream().map(NodeSpec::copy).toList());
        return c;
    }

    public String workflowId() {
        return workflow + "@v" + version;
    }
}
