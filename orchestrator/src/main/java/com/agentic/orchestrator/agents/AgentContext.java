package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.build.BuildRunner;
import com.agentic.orchestrator.context.ArtifactStore;
import com.agentic.orchestrator.graph.NodeSpec;
import com.agentic.orchestrator.state.RunState;
import com.agentic.orchestrator.workspace.Workspace;
import java.nio.file.Path;

/**
 * Everything an agent may see. {@code feedback} carries the previous failure (gate message,
 * failing tests, policy findings, reviewer comment) so a retry is informed, not blind.
 */
public record AgentContext(
        NodeSpec node,
        int attempt,
        String feedback,
        ArtifactStore artifacts,
        Workspace workspace,
        LlmCaller llm,
        BuildRunner build,
        RunState run,
        Path runDir) {
}
