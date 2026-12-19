package com.agentic.orchestrator.build;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

    private static final Pattern COMPILE_ERROR = Pattern.compile("^\\[ERROR] (/[^:]+\\.java):\\[(\\d+),\\d+] (.*)$");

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
        String output;
        int exit;
        try {
            deleteReports(workspace);
            Process p = new ProcessBuilder(cmd).directory(workspace.toFile()).redirectErrorStream(true).start();
            byte[] bytes = p.getInputStream().readAllBytes();
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new IllegalStateException("maven " + phase + " exceeded " + timeoutSeconds + "s");
            }
            output = new String(bytes, StandardCharsets.UTF_8);
            exit = p.exitValue();
        } catch (IOException e) {
            throw new IllegalStateException("cannot run maven: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        List<String> compileErrors = new ArrayList<>();
        for (String line : output.split("\\R")) {
            Matcher m = COMPILE_ERROR.matcher(line.strip());
            if (m.matches()) {
                String path = m.group(1);
                Path abs = Path.of(path);
                String rel = abs.startsWith(workspace.toAbsolutePath()) ? workspace.toAbsolutePath().relativize(abs).toString() : path;
                String entry = rel.replace('\\', '/') + ":" + m.group(2) + ": " + m.group(3);
                if (!compileErrors.contains(entry)) {
                    compileErrors.add(entry);
                }
            }
        }
        List<BuildResult.TestCaseResult> tests = "test".equals(phase) ? parseReports(workspace) : List.of();
        int failures = (int) tests.stream().filter(t -> "failed".equals(t.status())).count();
        int errors = (int) tests.stream().filter(t -> "error".equals(t.status())).count();
        int skipped = (int) tests.stream().filter(t -> "skipped".equals(t.status())).count();
        String tail = tail(output, 40);
        return new BuildResult(exit == 0, phase, compileErrors, tests.size(), failures, errors, skipped, tests,
                millis, tail);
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
