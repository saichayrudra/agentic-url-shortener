package com.agentic.orchestrator.agents;

/**
 * An agent has one responsibility, reads named artifacts, and returns a proposal. It never
 * writes to the workspace or the artifact store directly; its boundary (which paths it may
 * write) is enforced by the policy engine from the graph's {@code writes} list.
 */
public interface Agent {

    String name();

    AgentResult run(AgentContext context) throws Exception;
}
