# Assumptions and limitations

## Assumptions

- **Language and stack.** Java 21 with Spring Boot 4.2 for the service and plain Java for the
  orchestrator, per the candidate's preference. Maven is the build tool the orchestrator drives.
- **Scope of "URL shortener".** Single-region service with a relational database. Custom
  domains, user accounts, link ownership and QR codes are out of scope.
- **Admin model.** One shared admin key protects deactivation and analytics. Real deployments
  would use per-user authentication and authorization.
- **Analytics semantics.** A click is a GET redirect (HEAD is not counted); bots are classified
  by user agent and reported separately; "unique visitors" is per salted IP and user agent.
- **Agents.** The orchestrator targets a Maven project with `src/main` and `src/test`; agent
  prompts assume a Spring Boot service like this one. Other stacks need other prompts and a
  different `BuildRunner`.
- **Human decisions.** In the recorded runs, decisions come from `human-decisions.yaml` and are
  labelled `scripted` in the audit log. Manual mode is the real interface.
- **Release.** "Release" means a tagged, verified commit in the run's workspace and a
  `release.patch`. Deploying is out of scope; applying the patch to the main tree is a human step.

## Limitations

| Limitation | Effect | What it would take |
|---|---|---|
| **Live runs are partial.** A and B were run live (see [runs/live](runs/live/README.md)) but each stopped safely before release; C was not run live. Apart from those, no API key was available in the build environment. The agent answers in `scenarios/*/cassettes` were written offline and are labelled `provenance: authored-offline` everywhere they appear, including the second line of every console log. | The quality of live model output is not demonstrated; the engine's handling of agent output is. | `scripts/record-live.ps1` (Windows) or `scripts/record-live.sh` records A, B and C with a key from the environment and writes `recorded-live` answers with prompt hashes to `scenarios/*/live`, next to the authored ones. |
| `AnthropicLlmClient` and `RecordingLlmClient` are compiled and wired but have no automated test against the API. | A defect there would show up only in live use. | A recorded-live smoke test in CI with a key secret. |
| Replay matches recordings by node and call index. Only `recorded-live` cassettes carry a prompt hash, and a mismatch stops the run (RECORDING_STALE). Authored answers have no hash and are audited as `promptCheck: unverified`. | Authored answers still replay if prompts change; live recordings do not. | Re-record after prompt changes. |
| Code review is rule-based. | It does not judge naming, design or readability. | Add an advisory LLM review whose findings feed a human checkpoint. |
| No flaky-test detection in the router. | A flaky failure costs a route-back (and could trigger a safe stop). | Re-run failing tests once before classifying. |
| One run per process, local file storage for state. | No multi-user service, queueing or dashboard. | Move state and audit to a database, expose the CLI operations as an API. |
| Rate limiter and click queue are per instance and in memory. | Not suitable for multiple replicas as is. | Shared rate-limit store; durable click stream. |
| Tests use H2 in PostgreSQL mode. | PostgreSQL-specific behaviour is untested. | Testcontainers PostgreSQL profile. |
| Scenario changes are not merged into `url-shortener/`. | The module stays at its baseline; each scenario's result is its `release.patch`. | Intentional: each scenario starts from the same baseline, so A, B and C stay independent and re-runnable and their evidence stays comparable. Applying a patch is a human release step. |
| Generated tests run on the host, not in a sandbox. | Policy rules and a scrubbed environment reduce the risk but cannot rule out a determined bypass. | Run builds in a container with no network and no credentials (see [RISKS.md](RISKS.md)). |

## Requirements traceability

| Assessment requirement | Where |
|---|---|
| Create, redirect, aliases, validation, conflicts, analytics, stats, invalid and expired handling, errors, security and reliability controls | `url-shortener/`, [ARCHITECTURE.md](ARCHITECTURE.md) section 1 |
| Explicit dependency graph, states, sequential and parallel execution, joins, entry and exit gates | [WORKFLOW.md](WORKFLOW.md) |
| Persistent context, decision and execution lineage | `state.json`, `artifacts/`, `audit.jsonl` (`decision` events with rationale and input hashes) |
| Human approval checkpoints | CHANGE_APPROVAL, CLARIFICATION, RELEASE ([WORKFLOW.md](WORKFLOW.md#human-checkpoints)) |
| Bounded retries, fallback, rollback, safe stop, escalation, timeouts | Failure router, `docs-template` fallback, per-node revert, safe stop to baseline, CLARIFICATION escalation, per-node deadlines |
| Policy guardrails, restricted tool permissions, change-impact assessment | `PolicyEngine`, `writes` globs, design impact plus computed callers |
| Dynamic re-planning that keeps unaffected work | Input-hash invalidation; scenario C |
| Eight agents with responsibility, input, output, boundary | [ARCHITECTURE.md](ARCHITECTURE.md#agents) |
| Execution record fields and reliability metrics | `state.json`, `metrics.json`, `report.md` |
| Scenarios A, B, C with execution state and validation evidence | [SCENARIOS.md](SCENARIOS.md), [docs/runs](runs/README.md) |
| Unit and integration tests, testing strategy | [TESTING.md](TESTING.md) |
| Setup, risks, limitations, summary | [SETUP.md](SETUP.md), [RISKS.md](RISKS.md), this file, [SUMMARY.md](SUMMARY.md) |
