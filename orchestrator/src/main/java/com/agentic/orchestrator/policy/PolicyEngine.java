package com.agentic.orchestrator.policy;

import com.agentic.orchestrator.graph.Impact;
import com.agentic.orchestrator.workspace.FileEdit;
import com.agentic.orchestrator.workspace.Workspace;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Guardrails applied to every proposed change before it touches the workspace.
 *
 * <p>Security: secrets, process execution, disabled TLS checks. Compliance: no weakening or
 * disabling of tests. Change control: per-agent write permissions, protected paths, immutable
 * migrations, and risk classes (schema, build file, deletions) that require human approval.
 */
public class PolicyEngine {

    record SecretRule(String name, Pattern pattern) {
    }

    private static final List<SecretRule> SECRETS = List.of(
            new SecretRule("aws-access-key", Pattern.compile("AKIA[0-9A-Z]{16}")),
            new SecretRule("private-key", Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----")),
            new SecretRule("anthropic-key", Pattern.compile("sk-ant-[A-Za-z0-9_-]{20,}")),
            new SecretRule("hardcoded-credential", Pattern.compile(
                    "(?i)(password|passwd|secret|api[_-]?key|token)\\s*[:=]\\s*\"[^\"\\s$]{8,}\"")));

    private static final List<SecretRule> BANNED_MAIN = List.of(
            new SecretRule("process-execution", Pattern.compile("Runtime\\.getRuntime\\(\\)\\.exec|new ProcessBuilder\\(")),
            new SecretRule("system-exit", Pattern.compile("System\\.exit\\(")),
            new SecretRule("tls-verification-disabled", Pattern.compile("(?i)TrustAllCerts|ALLOW_ALL_HOSTNAME_VERIFIER|setHostnameVerifier\\(\\(")));

    /**
     * Generated tests are executed by the build, so they must not reach the environment, the network
     * or other processes: that would let a prompt-injected test read and send credentials. (The build
     * also runs with a scrubbed environment; these rules are the second layer.)
     */
    private static final List<SecretRule> BANNED_TEST = List.of(
            new SecretRule("process-execution", Pattern.compile("Runtime\\.getRuntime\\(\\)\\.exec|new ProcessBuilder\\(|ProcessHandle\\.")),
            new SecretRule("system-exit", Pattern.compile("System\\.exit\\(")),
            new SecretRule("environment-access", Pattern.compile("System\\.getenv\\b|ProcessEnvironment")),
            new SecretRule("outbound-network", Pattern.compile(
                    "\\.openConnection\\(|new\\s+Socket\\(|SocketChannel\\.open|HttpClient\\.new(HttpClient|Builder)\\(|new\\s+URL\\(")),
            new SecretRule("home-directory-access", Pattern.compile("System\\.getProperty\\(\\s*\"user\\.home\"|\\.ssh/|\\.aws/|\\.m2/settings")));

    private static final Pattern DISABLED_TEST = Pattern.compile("@Disabled|@Ignore\\b");
    private static final Pattern TEST_ANNOTATION = Pattern.compile("@(Test|ParameterizedTest)\\b");
    private static final int LARGE_CHANGE_LINES = 400;

    public PolicyReport evaluate(List<String> writeGlobs, List<FileEdit> edits, Workspace workspace) {
        List<PolicyFinding> findings = new ArrayList<>();
        int changedLines = 0;
        for (FileEdit edit : edits) {
            String path = edit.path() == null ? "" : edit.path().replace('\\', '/');
            String text = edit.introducedText();
            changedLines += text.split("\\R", -1).length;

            if (path.startsWith("/") || path.contains("..")) {
                findings.add(new PolicyFinding("path-escape", Severity.BLOCK, path, "path leaves the workspace"));
                continue;
            }
            if (!allowed(writeGlobs, path)) {
                findings.add(new PolicyFinding("write-permission", Severity.BLOCK, path,
                        "this agent may only write " + writeGlobs));
            }
            if (path.startsWith(".github/") || path.startsWith(".git/") || path.equals(".gitignore")) {
                findings.add(new PolicyFinding("protected-path", Severity.BLOCK, path, "CI and VCS files are protected"));
            }
            for (SecretRule rule : SECRETS) {
                Matcher m = rule.pattern().matcher(text);
                if (m.find()) {
                    findings.add(new PolicyFinding("secret:" + rule.name(), Severity.BLOCK, path,
                            "possible secret committed to source"));
                }
            }
            if (path.contains("src/main/")) {
                for (SecretRule rule : BANNED_MAIN) {
                    if (rule.pattern().matcher(text).find()) {
                        findings.add(new PolicyFinding("banned-api:" + rule.name(), Severity.BLOCK, path,
                                "banned API in production code"));
                    }
                }
            }
            if (path.contains("src/test/")) {
                for (SecretRule rule : BANNED_TEST) {
                    if (rule.pattern().matcher(text).find()) {
                        findings.add(new PolicyFinding("banned-api:" + rule.name(), Severity.BLOCK, path,
                                "banned API in test code (tests run during the build)"));
                    }
                }
            }
            if (path.contains("src/test/") && DISABLED_TEST.matcher(text).find()) {
                findings.add(new PolicyFinding("test-disabled", Severity.BLOCK, path, "tests may not be disabled"));
            }
            boolean exists = workspace != null && safeExists(workspace, path);
            if (path.contains("db/migration/")) {
                if (exists && !"create".equals(edit.op())) {
                    findings.add(new PolicyFinding("migration-immutable", Severity.BLOCK, path,
                            "applied migrations are immutable; add a new version instead"));
                } else {
                    findings.add(new PolicyFinding("schema-change", Severity.HIGH, path, "database schema change"));
                }
            }
            if (path.endsWith("pom.xml") || path.endsWith("build.gradle")) {
                findings.add(new PolicyFinding("build-file-change", Severity.HIGH, path,
                        "dependency or build change"));
            }
            if ("delete".equals(edit.op())) {
                Severity s = path.contains("src/test/") ? Severity.BLOCK : Severity.HIGH;
                findings.add(new PolicyFinding("file-deletion", s, path,
                        s == Severity.BLOCK ? "existing tests may not be deleted" : "file deletion"));
            }
            if (exists && path.contains("src/test/") && !"create".equals(edit.op())) {
                findings.addAll(baselineGuard(edit, path, workspace));
            }
            if (path.endsWith("application.yml") || path.endsWith("application.properties")) {
                findings.add(new PolicyFinding("config-change", Severity.MEDIUM, path, "runtime configuration change"));
            }
        }
        if (changedLines > LARGE_CHANGE_LINES) {
            findings.add(new PolicyFinding("large-change", Severity.MEDIUM, "*",
                    changedLines + " changed lines; review carefully"));
        }
        return new PolicyReport(findings, risk(findings));
    }

    /** Existing tests may gain assertions, never lose test methods. */
    private List<PolicyFinding> baselineGuard(FileEdit edit, String path, Workspace workspace) {
        List<PolicyFinding> out = new ArrayList<>();
        String before = workspace.read(path);
        String after = switch (edit.op()) {
            case "replace" -> edit.content();
            case "edit" -> before.contains(edit.find() == null ? "\u0000" : edit.find())
                    ? before.replace(edit.find(), edit.replace() == null ? "" : edit.replace()) : before;
            default -> before;
        };
        if (count(TEST_ANNOTATION, after) < count(TEST_ANNOTATION, before)) {
            out.add(new PolicyFinding("test-weakened", Severity.BLOCK, path, "existing test methods were removed"));
        } else {
            out.add(new PolicyFinding("existing-test-modified", Severity.MEDIUM, path, "an existing test was changed"));
        }
        return out;
    }

    private static int count(Pattern p, String text) {
        Matcher m = p.matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    static boolean allowed(List<String> globs, String path) {
        for (String glob : globs) {
            PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + glob);
            if (matcher.matches(Path.of(path))) {
                return true;
            }
        }
        return false;
    }

    private static boolean safeExists(Workspace ws, String path) {
        try {
            return ws.exists(path);
        } catch (RuntimeException e) {
            return false;
        }
    }

    static Impact risk(List<PolicyFinding> findings) {
        Severity max = findings.stream().map(PolicyFinding::severity).max(Enum::compareTo).orElse(Severity.INFO);
        return switch (max) {
            case BLOCK, HIGH -> Impact.HIGH;
            case MEDIUM -> Impact.MEDIUM;
            default -> Impact.LOW;
        };
    }
}
