package com.agentic.orchestrator.agents;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public class AgentRegistry {

    private final Map<String, Agent> agents = new LinkedHashMap<>();

    public static AgentRegistry standard() {
        AgentRegistry r = new AgentRegistry();
        r.register(new RequirementAnalysisAgent());
        r.register(new PlanningAgent());
        r.register(new ArchitectureAgent());
        r.register(new CodeGenerationAgent());
        r.register(new TestingAgent());
        r.register(new CodeReviewAgent());
        r.register(new DocumentationAgent());
        r.register(new ReleaseReadinessAgent());
        r.register(new CodebaseScanTool());
        r.register(new BuildAndTestTool());
        r.register(new DocsTemplateAgent());
        return r;
    }

    public AgentRegistry register(Agent agent) {
        agents.put(agent.name(), agent);
        return this;
    }

    public Agent get(String name) {
        Agent a = agents.get(name);
        if (a == null) {
            throw new IllegalArgumentException("unknown agent " + name);
        }
        return a;
    }

    public Set<String> names() {
        return agents.keySet();
    }
}
