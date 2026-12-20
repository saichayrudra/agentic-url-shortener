# Live runs (real model output)

These runs called the Anthropic API (`claude-opus-5-5`) with `scripts/record-live.ps1` on a
Windows laptop. Every agent answer in them is model output (`provenance: recorded-live`, with
the prompt's SHA-256), recorded under `scenarios/<s>/live/cassettes`. The human decisions were
made at the console by the person running the script (`--interactive`). Builds and tests were
real Maven runs, as in the authored runs. Each audit chain verifies
(`java -jar orchestrator/target/orchestrator.jar verify docs/runs/live/<run>`).

None of the four live runs reached a release. Each one stopped safely, reset the workspace to
the baseline and released nothing. They are committed because the reasons they stopped are
the evidence: the engine met real model behaviour and real API failures, and the runs exposed
five engine defects, all now fixed with tests (below). Scenario C was not recorded live; its
evidence remains the authored replay in [`../C-ambiguous`](../C-ambiguous/report.md).
B-brownfield-live-2 was run from a neutral folder, so it contains no local user name.

| Run | Outcome | What happened | LLM calls (tokens in / out) | Human wait | End-to-end |
|---|---|---|---|---|---|
| [A-greenfield-live](A-greenfield-live/report.md) | SAFE_STOPPED | The model raised 2 blocking questions the authored run did not (how bulk creation counts against the rate limit, and what happens when quota runs out mid-batch); the person answered at the console. Planning, design (after one truncated answer), T1 and T2 succeeded. The testing agent's answer was truncated at its output limit twice, so the node ran out of attempts. | 6 (28,704 / 33,553) | 5.4 min | 20.2 min |
| [A-greenfield-live-2](A-greenfield-live-2/report.md) | SAFE_STOPPED | Re-run after raising the output budget: no truncation. 1 blocking question answered. T1's first answer tried to *create* a file that exists (PATCH_CONFLICT); the retry succeeded. Testing succeeded (16 criteria mapped). T2's first answer did not compile and was rolled back; its retry got a billing error from the API (credit exhausted), which the engine classified as non-retryable and stopped on at once. | 8 (53,981 / 81,461) | 1.4 min | 9.8 min |
| [B-brownfield-live](B-brownfield-live/report.md) | SAFE_STOPPED | The model asked whether redirects could be cached by browsers (301 vs 302); answered at the console. Design succeeded after one truncated answer. T2's design listed only a test file, so the model correctly answered "no production change" with an empty edit list twice; the engine's validator treated an empty list as missing and stopped. That was an engine bug, now fixed (below). | 6 (21,768 / 19,013) | 0.7 min | 5.5 min |
| [B-brownfield-live-2](B-brownfield-live-2/report.md) | SAFE_STOPPED | Re-run with all earlier fixes. 2 blocking questions answered at the console (what an update to a deactivated link does; redirect caching). Plan of 3 tasks; T3 correctly made no production change (accepted now). T1's schema change needed approval twice: its first answer tried to *create* an existing file, the retry changed the proposal, so the first approval went **stale** and a person approved the new one at the console. T2 recovered from one invalid-JSON answer. The test code did not compile at first and was routed back to testing, which fixed it; then 4 of 87 tests failed and the router sent the work back to T1, T2 and T3. T1 was reverted, but T2 (built on T1) kept its commit, so T3's compile check failed on T2's code and T3 was blamed until its attempts ran out. That was an engine bug, now fixed (below). | 13 (89,551 / 102,740) | 12.7 min | 24.6 min |

## What the live runs changed in the engine

| Found live | Fix | Test |
|---|---|---|
| Answers truncated at `max_tokens` (adaptive thinking spends from the same budget); the retry resent the identical request | Streamed responses with a budget of at least 64,000 tokens (`ORCH_MAX_TOKENS`), one retry at the 128,000 ceiling | covered by the A-greenfield-live-2 run: no truncations |
| An empty `edits` list was rejected as "missing", so a correct "nothing to change" answer could never pass | Empty edits are accepted when the task's design names no `src/main` file, and rejected otherwise | `AgentOutputValidationTest.aCodeTaskMayChangeNothingOnlyWhenItsDesignNamesNoProductionFile` |
| A billing error arrived inside the stream after HTTP 200 and was reported as "API error 200" | Errors inside a stream are classified by their type (billing, auth, request: stop; overload, server: retry) | `AnthropicErrorClassificationTest` |
| Prompt hashes differed between Windows and Linux (CRLF in pretty-printed JSON) | LF on every OS; line endings normalised before hashing | `ReplayLlmClientTest.theSamePromptHashesTheSameOnEveryOs` |
| javac on Windows printed `/C:/Users/...` paths, which were not made relative, so retry feedback carried long local paths | Leading slash before a drive letter is dropped before relativising | `MavenBuildRunnerTest` |
| Route-back reverted a task lazily, when it restarted, so a dependent task's commit (T2 on T1) stayed on top of the reverted code and an unrelated task (T3) failed its compile check (B-brownfield-live-2) | On route-back, the targets and every code task built on them are reverted at once, newest first, and the dependents re-run | `OrchestratorTest.routeBackRevertsDependentTasksAtOnceNewestFirst` (fails without the fix) |
| Clarification questions the scripted decisions did not cover | Working as designed: the engine never invents a human answer; it paused and asked at the console | (behaviour) |

Each run was made before the fixes that followed it, so it shows the behaviour of the code at
the time. The recordings under `scenarios/<s>/live` hold the latest recording of each scenario
(A-greenfield-live-2 and B-brownfield-live-2); earlier runs keep their exported evidence here.

**Replaying these recordings.** Replay (`--recording live`) refuses the A recording: every answer is
reported RECORDING_STALE at the first call. The cause was a real cross-platform defect, also
found here: on Windows, Jackson's pretty printer ended lines with CRLF, so the JSON inside each
prompt, and therefore each prompt's hash, differed from the same prompt built on Linux.
Rebuilding the first prompt of A-greenfield-live-2 with CRLF line endings reproduces its
recorded hash exactly (`cddb5c071c29`), and with LF it does not, which confirms the cause and
that the recording is otherwise faithful. Prompts now use LF on every OS and hashes normalise
line endings (`ReplayLlmClientTest.theSamePromptHashesTheSameOnEveryOs`), so recordings made
from now on replay on any machine. The hashes of the first three runs were left as recorded rather
than rewritten. B-brownfield-live-2 was recorded after the fix, so its prompts hash the same
on any OS: replaying it on Linux matches the Windows-recorded hash of its first prompt
(`promptCheck: matched`); its replay now takes a different path at the route-back because of the fix above,
so it is evidence rather than a replayable demo.

Note: the run directories contain the recording machine's local paths in `state.json` and
`audit.jsonl`; they are part of the hash chain and were left as recorded.
