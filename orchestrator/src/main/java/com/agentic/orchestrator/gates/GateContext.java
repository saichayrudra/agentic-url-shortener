package com.agentic.orchestrator.gates;

import com.agentic.orchestrator.agents.AgentResult;
import com.agentic.orchestrator.build.BuildRunner;
import com.agentic.orchestrator.context.ArtifactStore;
import com.agentic.orchestrator.graph.GraphSpec;
import com.agentic.orchestrator.graph.GraphValidator;
import com.agentic.orchestrator.graph.NodeSpec;
import com.agentic.orchestrator.policy.PolicyReport;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.workspace.Workspace;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.Optional;

/** What a gate can inspect: the node's pending (not yet committed) output plus the run so far. */
public record GateContext(
        NodeSpec node,
        AgentResult pending,
        PolicyReport policy,
        ArtifactStore artifacts,
        Workspace workspace,
        BuildRunner build,
        RunState run,
        GraphSpec staticGraph,
        GraphValidator validator,
        Path runDir) {

    /** The pending version of an artifact if this node produces it, else the stored one. */
    public Optional<JsonNode> artifact(String name) {
        if (pending != null && pending.artifacts.containsKey(name)) {
            return Optional.of(pending.artifacts.get(name));
        }
        return artifacts.content(name);
    }
}
