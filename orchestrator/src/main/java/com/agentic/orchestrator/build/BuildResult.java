package com.agentic.orchestrator.build;

import java.util.List;

/**
 * Outcome of compiling or testing the workspace.
 *
 * @param compileErrors "path:line: message" for each compiler error
 */
public record BuildResult(
        boolean success,
        String phase,
        List<String> compileErrors,
        int testsRun,
        int failures,
        int errors,
        int skipped,
        List<TestCaseResult> tests,
        long durationMillis,
        String outputTail) {

    public record TestCaseResult(String id, String status, String message) {
    }

    public boolean compileFailed() {
        return !compileErrors.isEmpty();
    }

    public List<TestCaseResult> failedTests() {
        return tests.stream().filter(t -> !"passed".equals(t.status()) && !"skipped".equals(t.status())).toList();
    }
}
