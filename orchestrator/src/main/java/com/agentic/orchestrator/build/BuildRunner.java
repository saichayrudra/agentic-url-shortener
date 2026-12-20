package com.agentic.orchestrator.build;

import java.nio.file.Path;

/** The only tool agents' work is validated with. Tests substitute a fake; scenarios use Maven. */
public interface BuildRunner {

    BuildResult compile(Path workspace);

    BuildResult test(Path workspace);
}
