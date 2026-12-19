package com.agentic.orchestrator.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Minimal git wrapper. The workspace has its own repository, separate from the project's. */
final class Git {

    private final Path dir;

    Git(Path dir) {
        this.dir = dir;
    }

    String run(String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.add("-c");
        cmd.add("user.name=orchestrator");
        cmd.add("-c");
        cmd.add("user.email=orchestrator@localhost");
        cmd.add("-c");
        cmd.add("commit.gpgsign=false");
        cmd.add("-c");
        cmd.add("core.autocrlf=false"); // byte-exact checkouts on Windows too, so edits and hashes match

        cmd.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IllegalStateException("git " + String.join(" ", args) + " timed out");
            }
            if (p.exitValue() != 0) {
                throw new GitException("git " + String.join(" ", args) + " failed: " + out.strip());
            }
            return out.strip();
        } catch (IOException e) {
            throw new IllegalStateException("cannot run git", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted running git", e);
        }
    }

    static class GitException extends RuntimeException {
        GitException(String message) {
            super(message);
        }
    }
}
