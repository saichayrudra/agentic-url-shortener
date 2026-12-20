package com.agentic.orchestrator.engine;

import java.nio.file.Path;

/**
 * @param mode replay (default, offline), live or record
 * @param decisionsMode scripted (use the scenario's human-decisions.yaml) or manual (pause for CLI)
 */
public record RunConfig(
        Path scenarioDir,
        Path sourceDir,
        Path runsDir,
        String runId,
        String mode,
        String fault,
        String decisionsMode,
        Path graphFile,
        boolean mavenOffline) {
}
