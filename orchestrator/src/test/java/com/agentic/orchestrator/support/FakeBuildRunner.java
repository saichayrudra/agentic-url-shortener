package com.agentic.orchestrator.support;

import com.agentic.orchestrator.build.BuildResult;
import com.agentic.orchestrator.build.BuildRunner;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** Compiles always succeed; test results are scripted, then default to all green. */
public class FakeBuildRunner implements BuildRunner {

    public final Deque<BuildResult> scripted = new ArrayDeque<>();
    public BuildResult always;
    public int testRuns;
    /** Simulates a hung build that ignores interrupts. */
    public long hangMillis;
    /** True while a simulated hung build is running. */
    public volatile boolean hanging;
    /** Lets a test end a simulated hang so it does not keep a CPU busy after the test. */
    public volatile boolean releaseHang;

    public static BuildResult green() {
        return new BuildResult(true, "test", List.of(), 3, 0, 0, 0, List.of(
                new BuildResult.TestCaseResult("demo.AppTest#existing", "passed", null),
                new BuildResult.TestCaseResult("demo.FeatureTest#a", "passed", null),
                new BuildResult.TestCaseResult("demo.FeatureTest#b", "passed", null)), 5, "");
    }

    public static BuildResult failing(String testId) {
        return new BuildResult(false, "test", List.of(), 3, 1, 0, 0, List.of(
                new BuildResult.TestCaseResult("demo.AppTest#existing", "passed", null),
                new BuildResult.TestCaseResult("demo.FeatureTest#a", testId.endsWith("#a") ? "failed" : "passed",
                        testId.endsWith("#a") ? "expected 302 but was 200" : null),
                new BuildResult.TestCaseResult("demo.FeatureTest#b", testId.endsWith("#b") ? "failed" : "passed",
                        testId.endsWith("#b") ? "expected 410 but was 302" : null)), 5, "");
    }

    @Override
    public BuildResult compile(Path workspace) {
        return new BuildResult(true, "compile", List.of(), 0, 0, 0, 0, List.of(), 1, "");
    }

    @Override
    public BuildResult test(Path workspace) {
        testRuns++;
        if (hangMillis > 0) {
            hanging = true;
            long until = System.currentTimeMillis() + hangMillis;
            while (System.currentTimeMillis() < until && !releaseHang) {
                Thread.onSpinWait(); // deliberately ignores interrupts
            }
            hanging = false;
        }
        if (always != null) {
            return always;
        }
        return scripted.isEmpty() ? green() : scripted.pop();
    }
}
