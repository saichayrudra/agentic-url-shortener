package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.build.BuildResult;
import com.agentic.orchestrator.util.Json;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Tool node and synchronization point: runs once code generation and test writing have both
 * finished, compiles everything and runs the full test suite, old tests included.
 */
public class BuildAndTestTool implements Agent {

    @Override
    public String name() {
        return "build-test";
    }

    @Override
    public AgentResult run(AgentContext ctx) {
        ctx.workspace().lock().lock();
        BuildResult result;
        try {
            result = ctx.build().test(ctx.workspace().root());
        } finally {
            ctx.workspace().lock().unlock();
        }
        ObjectNode report = Json.MAPPER.valueToTree(result);
        report.remove("outputTail");
        report.put("workspaceHead", ctx.workspace().head());
        if (!result.success() && result.testsRun() == 0 && result.compileErrors().isEmpty()) {
            report.put("outputTail", result.outputTail());
        }
        AgentResult r = new AgentResult().artifact("test_report", report);
        r.summary = result.testsRun() + " tests, " + result.failures() + " failures, " + result.errors()
                + " errors, " + result.compileErrors().size() + " compile errors";
        return r;
    }
}
