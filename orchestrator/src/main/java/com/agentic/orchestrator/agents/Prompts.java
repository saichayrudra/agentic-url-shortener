package com.agentic.orchestrator.agents;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

final class Prompts {

    private Prompts() {
    }

    static String load(String agent) {
        try (InputStream in = Prompts.class.getResourceAsStream("/prompts/" + agent + ".md")) {
            if (in == null) {
                throw new IllegalStateException("missing prompt for agent " + agent);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
