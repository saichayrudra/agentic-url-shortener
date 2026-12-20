# Testing strategy

Three layers, each answering a different question.

| Layer | Question | Where | Count | Runtime |
|---|---|---|---|---|
| Service tests | Does the URL shortener behave as specified, including failure paths? | `url-shortener/src/test` | 55 | ~15 s |
| Orchestrator unit and engine tests | Do the graph, gates, policy, router, audit, metrics and workspace behave correctly, including every governance path? | `orchestrator/src/test` (default) | 62 | ~10 s |
| End-to-end scenarios | Does the whole system turn requirements into a verified change on the real codebase? | `orchestrator/src/test/.../scenario` (`-Pscenarios`) | 5 runs | ~2 min |

All counts are from the last local run on this branch, and CI runs all three layers.

## 1. URL shortener

- **Unit tests** for the pure parts: `UrlValidatorTest` (25 parameterized cases: schemes,
  credentials, loopback, private, link-local, CGNAT, ULA, metadata hosts, decimal and hex IP
  encodings, length), `AliasPolicyTest`, `CodeGeneratorTest`, `ClickClassifierTest`,
  `RateLimiterTest` (token bucket refill with a controllable clock), `InsecureDefaultsCheckTest`
  (placeholder admin key or visitor salt are reported).
- **Integration tests** (`@SpringBootTest` + MockMvc, in-memory H2 per context, real Flyway
  migrations, real cache) for the HTTP contract: create with generated code and alias, alias
  conflicts and reserved words, validation errors, expiry (410) using a mutable clock,
  deactivation with and without the admin key taking effect immediately (cache eviction), rate limiting
  (429 with `Retry-After`), analytics aggregation (unique visitors, per-day series, referrers,
  devices, browsers, bots excluded, HEAD not counted), stats needing the admin key and a valid window, expired links not counted, health endpoint.
- Time is injected (`Clock`), so expiry and analytics are tested without sleeping.
- Click recording is asynchronous in production; tests flush the queue explicitly and the test
  profile sets a long flush interval so the scheduler cannot race them. (The scenario runs
  exposed that race under CPU load; it is fixed in `application-test.yml`.)

## 2. Orchestrator

| Test class | Covers |
|---|---|
| `GraphValidatorTest` | the default graph and its parallel waves, cycles, unknown dependencies, agents and gates, inputs nobody produces, HIGH impact without approval, expanded task graphs |
| `PolicyEngineTest` | risk levels, secrets, banned APIs, write permissions, migration immutability, schema change HIGH, build and CI file changes, disabled, deleted or weakened tests, generated tests that start processes, read the environment, open sockets or read home-directory credentials |
| `FailureRouterTest` | retry then stop, stale or missing recordings and LLM configuration errors stop at once (no retry), fallback, route-back to the owning task, unknown owner, test compile errors to the testing stage, convergence safe stop, clarification escalation, budgets |
| `AuditLogTest` | hash chaining and continuation after reopen, tamper detection (edited, deleted or reordered events) |
| `MetricsCalculatorTest` | success, retry and rollback rates, MTTR, human wait, end-to-end latency from events |
| `WorkspaceTest` | copying without build output, apply and commit, failed edits leave the workspace untouched, ambiguous edits refused, path escapes refused, revert of exactly one commit |
| `OrchestratorTest` | the engine with fake agents and a fake build: happy path with parallel tasks, route-back recovery, route-back reverting dependent tasks at once (newest first), convergence safe stop, pause and resume, clarification, amendment with selective re-plan, rejection making an approval stale, policy safe stop, documentation fallback, timeout, a hung build that ignores interrupts (the run safe-stops within seconds instead of freezing) |
| `MavenBuildRunnerTest` | the child build gets only allowlisted environment variables (no API keys), a hanging process is killed at its timeout, compile errors parsed from Unix and Windows paths, surefire parsing |
| `ReplayLlmClientTest` | a matching prompt hash replays, a different one is refused as RECORDING_STALE, authored answers are `unverified`, the same prompt hashes the same on Windows and Linux |
| `AnthropicErrorClassificationTest` | auth, billing and request errors stop the run; overload and server errors retry, including errors that arrive inside a stream |
| `GatesTest` | entry and exit gates pass and fail on the right evidence, and failures point at the owning criterion |
| `AgentOutputValidationTest` | malformed or incomplete agent output is rejected before it reaches the workspace |

Fakes are used only where they isolate the engine (agents, build); the workspace, git, audit
log, artifact store and gates are real in every engine test.

## 3. End-to-end scenarios

`ScenarioEndToEndTest` runs the committed scenarios through the real CLI against the real
`url-shortener` module. Agents replay recorded answers; everything else is real, including
`mvn compile` gates and the full `mvn test` run of the changed codebase.

| Test | Asserts |
|---|---|
| A greenfield | completes; T2 depends on T1; audit chain valid; release patch written |
| B brownfield | design rejected once then approved; T2 routed back after the real failing test and fixed; T1 kept; one rollback |
| B persistent defect | safe stop on non-convergence, workspace reset, exit code 2 |
| C ambiguous | clarification then amendment (requirement v3); T1 and T2 not re-run; T3 added; one stale approval; no code task invalidated |
| Manual decisions | run pauses (exit 3), `approve` and `resume` through the CLI complete it |

## Acceptance criteria to tests

Inside each scenario, the Testing agent maps every acceptance criterion to test ids, the
`every_ac_has_test` gate checks the tests exist, and the Code Review agent checks each mapped
test actually ran and passed in the surefire results. The mapping is in each run's
`artifacts/test_plan/` and the results in `artifacts/test_report/`.

## What is not tested

- Live LLM mode has no automated test (it needs a key and costs money). It was exercised by
  hand: scenarios A and B each ran live twice against the API
  ([docs/runs/live](runs/live/README.md)), and every defect those runs found now has a test
  (`AnthropicErrorClassificationTest`, the empty-edit case in `AgentOutputValidationTest`, the
  cross-OS hash case in `ReplayLlmClientTest`, the `/C:/` path case in `MavenBuildRunnerTest`,
  and `OrchestratorTest.routeBackRevertsDependentTasksAtOnceNewestFirst`); the output-budget
  fix is covered only by the second live A run, which had no truncations. See [ASSUMPTIONS.md](ASSUMPTIONS.md).
- Load and soak behaviour of the shortener (rate limiter, click queue under sustained load).
- PostgreSQL itself; migrations are written for it but tests use H2 in PostgreSQL mode.
