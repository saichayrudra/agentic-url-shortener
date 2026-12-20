package com.agentic.orchestrator.support;

import com.agentic.orchestrator.agents.Agent;
import com.agentic.orchestrator.agents.AgentContext;
import com.agentic.orchestrator.agents.AgentResult;
import java.util.function.Function;

public record FakeAgent(String name, Function<AgentContext, AgentResult> body) implements Agent {

    @Override
    public AgentResult run(AgentContext context) {
        return body.apply(context);
    }
}
