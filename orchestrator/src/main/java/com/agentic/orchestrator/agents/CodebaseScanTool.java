package com.agentic.orchestrator.agents;

/** Tool node: indexes the workspace so later stages reason about real code, not guesses. */
public class CodebaseScanTool implements Agent {

    @Override
    public String name() {
        return "codebase-scan";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        var index = CodebaseScanner.scan(ctx.workspace());
        AgentResult r = new AgentResult().artifact("codebase_index", index);
        r.summary = index.path("files").size() + " files, " + index.path("endpoints").size() + " endpoints, "
                + index.path("testMethodCount").asInt() + " test methods";
        return r;
    }
}
