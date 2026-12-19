package com.agentic.orchestrator.build;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** Runs real Maven builds in the workspace and parses compiler output and Surefire reports. */
public class MavenBuildRunner implements BuildRunner {

    private static final Pattern COMPILE_ERROR = Pattern.compile(
            "^\\[ERROR] ((?:[A-Za-z]:)?[\\\\/][^\\[]+?\\.java):\\[(\\d+),\\d+] (.*)$");

    private final boolean offline;
    private final long timeoutSeconds;

    public MavenBuildRunner(boolean offline, long timeoutSeconds) {
        this.offline = offline;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public BuildResult compile(Path workspace) {
        return run(workspace, "compile", List.of("compile"));
    }

    @Override
    public BuildResult test(Path workspace) {
        return run(workspace, "test", List.of("test"));
    }

    private BuildResult run(Path workspace, String phase, List<String> goals) {
        List<String> cmd = new ArrayList<>(List.of(mvn(), "-B", "-Dstyle.color=never"));
        if (offline) {
            cmd.add("-o");
        }
        cmd.addAll(goals);
        long start = System.nanoTime();
        ProcessResult r = exec(cmd, workspace, timeoutSeconds, () -> deleteReports(workspace));
        if (r.timedOut()) {
            throw new BuildTimeoutException("maven " + phase + " exceeded " + timeoutSeconds + "s and was killed");
        }
        String output = r.output();
        int exit = r.exitCode();
        long millis = (System.nanoTime() - start) / 1_000_000;
        List<String> compileErrors = parseCompileErrors(output, workspace);
        List<BuildResult.TestCaseResult> tests = "test".equals(phase) ? parseReports(workspace) : List.of();
        int failures = (int) tests.stream().filter(t -> "failed".equals(t.status())).count();
        int errors = (int) tests.stream().filter(t -> "error".equals(t.status())).count();
        int skipped = (int) tests.stream().filter(t -> "skipped".equals(t.status())).count();
        String tail = tail(output, 40);
        return new BuildResult(exit == 0, phase, compileErrors, tests.size(), failures, errors, skipped, tests,
                millis, tail);
    }

    /** Turns javac errors in Maven output into "relative/path.java:line: message" (Unix or Windows paths). */
    static List<String> parseCompileErrors(String output, Path workspace) {
        List<String> compileErrors = new ArrayList<>();
        for (String line : output.split("\\R")) {
            Matcher m = COMPILE_ERROR.matcher(line.strip());
            if (m.matches()) {
                String rel = relativeTo(m.group(1), workspace.toAbsolutePath().normalize().toString());
                String entry = rel + ":" + m.group(2) + ": " + m.group(3);
                if (!compileErrors.contains(entry)) {
                    compileErrors.add(entry);
                }
            }
        }
        return compileErrors;
    }

    /**
     * Makes a compiler-reported path relative to the workspace root, using '/' separators. Works on
     * strings, not {@link Path}, so the result does not depend on the OS the engine runs on: Maven on
     * Windows reports {@code C:\\ws\\src\\...}, on Unix {@code /ws/src/...}. Drive letters compare
     * case-insensitively. Paths outside the workspace are returned whole, with '/' separators.
     */
    /** Recent javac on Windows prints "/C:/Users/..." (URI style); drop the slash before the drive. */
    private static String stripUriSlash(String p) {
        return p.length() > 2 && p.charAt(0) == '/' && p.charAt(2) == ':' && Character.isLetter(p.charAt(1))
                ? p.substring(1) : p;
    }

    static String relativeTo(String path, String workspaceRoot) {
        String p = stripUriSlash(path.replace('\\', '/'));
        String root = stripUriSlash(workspaceRoot.replace('\\', '/'));
        if (!root.endsWith("/")) {
            root = root + "/";
        }
        boolean windowsStyle = root.length() > 1 && root.charAt(1) == ':';
        return p.regionMatches(windowsStyle, 0, root, 0, root.length()) ? p.substring(root.length()) : p;
    }

    /**
     * Environment variables the build may see. Everything else (API keys, cloud credentials, tokens)
     * is removed, because the build runs tests that agents wrote.
     */
    static final Set<String> ENV_ALLOWLIST = Set.of(
            "PATH", "HOME", "USER", "LANG", "LC_ALL", "TZ", "TMPDIR", "TEMP", "TMP",
            "JAVA_HOME", "MAVEN_HOME", "M2_HOME", "MAVEN_OPTS", "JAVA_TOOL_OPTIONS",
            "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY",
            // Windows needs these to start a JVM and mvn.cmd
            "SYSTEMROOT", "SYSTEMDRIVE", "WINDIR", "COMSPEC", "PATHEXT", "USERPROFILE", "USERNAME", "HOMEDRIVE",
            "HOMEPATH", "APPDATA", "LOCALAPPDATA", "PROGRAMDATA", "PROGRAMFILES", "PROGRAMFILES(X86)",
            "NUMBER_OF_PROCESSORS", "PROCESSOR_ARCHITECTURE", "OS", "COMPUTERNAME");

    static boolean allowedEnv(String name) {
        return ENV_ALLOWLIST.contains(name.toUpperCase(java.util.Locale.ROOT));
    }

    record ProcessResult(int exitCode, String output, boolean timedOut) {
    }

    /**
     * Runs a command with a scrubbed environment. Output goes to a temporary file rather than a pipe,
     * so waiting cannot block on a full pipe and the timeout always applies; on timeout the whole
     * process tree is killed.
     */
    @FunctionalInterface
    interface Preparation {
        void run() throws IOException;
    }

    static ProcessResult exec(List<String> cmd, Path dir, long timeoutSeconds, Preparation before) {
        Path log = null;
        try {
            log = Files.createTempFile("orchestrator-build-", ".log");
            if (before != null) {
                before.run();
            }
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true)
                    .redirectOutput(log.toFile());
            Map<String, String> env = pb.environment();
            env.keySet().removeIf(k -> !allowedEnv(k));
            Process p = pb.start();
            boolean finished;
            try {
                finished = p.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                killTree(p);
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for the build", e);
            }
            if (!finished) {
                killTree(p);
                return new ProcessResult(-1, Files.readString(log, StandardCharsets.UTF_8), true);
            }
            return new ProcessResult(p.exitValue(), Files.readString(log, StandardCharsets.UTF_8), false);
        } catch (IOException e) {
            throw new IllegalStateException("cannot run " + cmd.getFirst() + ": " + e.getMessage(), e);
        } finally {
            if (log != null) {
                try {
                    Files.deleteIfExists(log);
                } catch (IOException ignored) {
                    // temp file; the OS cleans it up
                }
            }
        }
    }

    private static void killTree(Process p) {
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
        try {
            p.waitFor(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The build did not finish within its timeout and was killed. */
    public static class BuildTimeoutException extends RuntimeException {
        public BuildTimeoutException(String message) {
            super(message);
        }
    }

    static List<BuildResult.TestCaseResult> parseReports(Path workspace) {
        Path dir = workspace.resolve("target/surefire-reports");
        List<BuildResult.TestCaseResult> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.getFileName().toString().matches("TEST-.*\\.xml")).sorted().toList()) {
                DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
                dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                Document doc = dbf.newDocumentBuilder().parse(f.toFile());
                NodeList cases = doc.getElementsByTagName("testcase");
                for (int i = 0; i < cases.getLength(); i++) {
                    Element c = (Element) cases.item(i);
                    String id = c.getAttribute("classname") + "#" + c.getAttribute("name").replaceAll("\\(.*\\)$", "");
                    String status = "passed";
                    String message = null;
                    for (String tag : List.of("failure", "error", "skipped")) {
                        NodeList n = c.getElementsByTagName(tag);
                        if (n.getLength() > 0) {
                            status = switch (tag) {
                                case "failure" -> "failed";
                                case "error" -> "error";
                                default -> "skipped";
                            };
                            message = ((Element) n.item(0)).getAttribute("message");
                            if (message != null && message.length() > 300) {
                                message = message.substring(0, 300);
                            }
                            break;
                        }
                    }
                    out.add(new BuildResult.TestCaseResult(id, status, message));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("cannot parse surefire reports: " + e.getMessage(), e);
        }
        return out;
    }

    private static void deleteReports(Path workspace) throws IOException {
        Path dir = workspace.resolve("target/surefire-reports");
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                for (Path f : files.toList()) {
                    Files.deleteIfExists(f);
                }
            }
        }
    }

    private static String mvn() {
        return System.getProperty("os.name").toLowerCase().contains("win") ? "mvn.cmd" : "mvn";
    }

    private static String tail(String text, int lines) {
        String[] all = text.split("\\R");
        int from = Math.max(0, all.length - lines);
        return String.join("\n", java.util.Arrays.copyOfRange(all, from, all.length));
    }
}
