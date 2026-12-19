package com.agentic.orchestrator.graph;

import com.agentic.orchestrator.util.Json;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;

public final class GraphLoader {

    public static final String DEFAULT_GRAPH = "/graphs/sdlc-graph.yaml";

    private GraphLoader() {
    }

    public static GraphSpec load(Path path) {
        return Json.readYaml(path, GraphSpec.class);
    }

    public static GraphSpec loadDefault() {
        try (InputStream in = GraphLoader.class.getResourceAsStream(DEFAULT_GRAPH)) {
            if (in == null) {
                throw new IllegalStateException("default graph missing from classpath");
            }
            return Json.YAML.readValue(in, GraphSpec.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
