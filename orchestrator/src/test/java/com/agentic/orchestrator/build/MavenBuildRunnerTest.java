package com.agentic.orchestrator.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MavenBuildRunnerTest {

    @TempDir
    Path ws;

    private static boolean unix() {
        return !System.getProperty("os.name").toLowerCase().contains("win");
    }

    @Test
    void childProcessesSeeOnlyAllowlistedEnvironmentVariables() {
        // `env` on Unix, `set` on Windows: both print the child's whole environment as NAME=value
        List<String> printEnv = unix() ? List.of("env") : List.of("cmd.exe", "/c", "set");
        MavenBuildRunner.ProcessResult r = MavenBuildRunner.exec(printEnv, ws, 10, null);
        assertThat(r.timedOut()).isFalse();
        for (String line : r.output().split("\\R")) {
            if (line.contains("=")) {
                String name = line.substring(0, line.indexOf('='));
                if (name.isEmpty() || name.equalsIgnoreCase("PROMPT")) {
                    continue; // cmd.exe defines these itself; they do not come from the parent
                }
                assertThat(MavenBuildRunner.allowedEnv(name)).as(name).isTrue();
            }
        }
        assertThat(r.output()).doesNotContain("ANTHROPIC");
    }

    @Test
    void aHangingBuildIsKilledAtTheTimeout() {
        long start = System.nanoTime();
        // A shell whose child keeps producing output and never exits, like mvn.cmd starting java on
        // Windows. The old pipe-draining code waited forever; the runner must kill the whole tree.
        List<String> hang = unix()
                ? List.of("sh", "-c", "while true; do echo tick; sleep 0.1; done")
                : List.of("cmd.exe", "/c", "ping -n 120 127.0.0.1");
        MavenBuildRunner.ProcessResult r = MavenBuildRunner.exec(hang, ws, 1, null);
        assertThat(r.timedOut()).isTrue();
        assertThat(r.output()).contains(unix() ? "tick" : "127.0.0.1");
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(8_000);
    }

    @Test
    void compileErrorsInsideTheWorkspaceBecomeRelativeOnThisOs() {
        // Paths as Maven prints them on whatever OS runs this test (backslashes on Windows).
        String inside = ws.toAbsolutePath().resolve("src/main/java/a/B.java").toString();
        String out = "[ERROR] " + inside + ":[12,5] cannot find symbol\n"
                + "[ERROR] " + inside + ":[12,5] cannot find symbol\n" // duplicates are dropped
                + "[INFO] unrelated\n";
        assertThat(MavenBuildRunner.parseCompileErrors(out, ws))
                .containsExactly("src/main/java/a/B.java:12: cannot find symbol");
    }

    @Test
    void compilerPathsAreRelativisedTheSameWayForUnixAndWindowsRoots() {
        assertThat(MavenBuildRunner.relativeTo("/work/ws/src/main/java/a/B.java", "/work/ws"))
                .isEqualTo("src/main/java/a/B.java");
        assertThat(MavenBuildRunner.relativeTo("C:\\work\\ws\\src\\main\\java\\a\\C.java", "C:\\work\\ws"))
                .isEqualTo("src/main/java/a/C.java");
        assertThat(MavenBuildRunner.relativeTo("c:\\work\\ws\\src\\a\\C.java", "C:\\work\\ws\\"))
                .isEqualTo("src/a/C.java"); // drive letter case differs
        assertThat(MavenBuildRunner.relativeTo("/work/wsx/src/B.java", "/work/ws"))
                .isEqualTo("/work/wsx/src/B.java"); // a sibling directory is not inside
        assertThat(MavenBuildRunner.relativeTo("/C:/work/ws/src/main/java/a/D.java", "C:\\work\\ws"))
                .isEqualTo("src/main/java/a/D.java"); // URI-style path, as javac printed it in a live run
        assertThat(MavenBuildRunner.relativeTo("D:\\other\\C.java", "C:\\work\\ws"))
                .isEqualTo("D:/other/C.java");
    }

    @Test
    void windowsStyleCompilerLinesAreRecognised() {
        String out = "[ERROR] C:\\work\\ws\\src\\main\\java\\a\\C.java:[3,1] ';' expected";
        assertThat(MavenBuildRunner.parseCompileErrors(out, ws)).hasSize(1);
        assertThat(MavenBuildRunner.parseCompileErrors("[ERROR] /C:/work/ws/src/main/java/a/D.java:[3,1] x", ws))
                .containsExactly("C:/work/ws/src/main/java/a/D.java:3: x");
        assertThat(MavenBuildRunner.parseCompileErrors(out, ws).get(0)).endsWith("src/main/java/a/C.java:3: ';' expected");
    }

    @Test
    void surefireReportsBecomePerTestResults() throws Exception {
        Path reports = Files.createDirectories(ws.resolve("target/surefire-reports"));
        Files.writeString(reports.resolve("TEST-a.BTest.xml"), """
                <?xml version="1.0" encoding="UTF-8"?>
                <testsuite name="a.BTest" tests="3">
                  <testcase name="passes" classname="a.BTest"/>
                  <testcase name="fails" classname="a.BTest"><failure message="expected 1 but was 2"/></testcase>
                  <testcase name="param(String)[1]" classname="a.BTest"><skipped/></testcase>
                </testsuite>
                """);
        List<BuildResult.TestCaseResult> results = MavenBuildRunner.parseReports(ws);
        assertThat(results).extracting(BuildResult.TestCaseResult::id, BuildResult.TestCaseResult::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("a.BTest#passes", "passed"),
                        org.assertj.core.groups.Tuple.tuple("a.BTest#fails", "failed"),
                        org.assertj.core.groups.Tuple.tuple("a.BTest#param(String)[1]", "skipped"));
        assertThat(results.get(1).message()).isEqualTo("expected 1 but was 2");
    }
}
