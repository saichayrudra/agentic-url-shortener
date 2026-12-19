package com.agentic.orchestrator.state;

import com.agentic.orchestrator.util.Json;
import java.nio.file.Path;

public final class StateStore {

    public static final String FILE = "state.json";

    private StateStore() {
    }

    public static void save(Path runDir, RunState state) {
        Json.writePretty(runDir.resolve(FILE), state);
    }

    public static RunState load(Path runDir) {
        return Json.read(runDir.resolve(FILE), RunState.class);
    }
}
