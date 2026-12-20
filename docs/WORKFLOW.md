# Workflow and dependency graph

Source of truth: [`orchestrator/src/main/resources/graphs/sdlc-graph.yaml`](../orchestrator/src/main/resources/graphs/sdlc-graph.yaml).
Check it with `java -jar orchestrator/target/orchestrator.jar validate-graph`.

## Graph

```mermaid
flowchart LR
    RS[(requirement_source)] --> RA[requirement_analysis]
    CS[codebase_scan]
    RA --> PL[planning]
    CS --> PL
    PL --> DE[design<br/>approval if HIGH risk]
    DE --> CG1[code_generation:T1]
    DE --> CG2[code_generation:T2 ...]
    CG1 -. plan dependency .-> CG2
    DE --> TE[testing]
    CG1 --> BT{{build_and_test<br/>join}}
    CG2 --> BT
    TE --> BT
    BT --> CR[code_review]
    BT --> DO[documentation<br/>fallback: docs-template]
    CR --> RR{{release_readiness<br/>join, human sign-off}}
    DO --> RR
```

Execution waves (nodes in one wave run in parallel):

```
[requirement_analysis, codebase_scan] → [planning] → [design]
  → [code_generation:T*, testing] → [build_and_test] → [code_review, documentation] → [release_readiness]
```

`code_generation` is a template. When design succeeds, the engine creates one node per planned
task with the plan's `dependsOn` between them, rewires `build_and_test` to depend on all of
them, validates the expanded graph and continues. Tasks without dependencies run in parallel.

## Node contract

| Field | Meaning |
|---|---|
| `dependsOn` | Synchronization: a node starts only when every dependency SUCCEEDED and no ancestor is still running or invalidated. |
| `inputs` / `outputs` | Artifacts read and produced. The hashes of inputs at start are recorded; re-planning compares them. Every input must be produced upstream (validated). |
| `entryGates` | Checked before the agent runs. Every node also gets `inputs_available` and `budget_available`. |
| `exitGates` | Checked on the agent's result before anything is accepted or applied. |
| `writes` | Globs the node may write. Anything else is a BLOCK policy finding. |
| `approval` | `NONE`, `ON_HIGH_RISK` (risk = max of agent-declared and policy-assessed risk), or `ALWAYS`. |
| `impact` | The stage's own impact. HIGH requires an approval policy (validated). |
| `maxAttempts`, `timeoutSeconds` | Bounded retries and a deadline; on timeout the agent is cancelled and the node fails with TIMEOUT. |
| `fallback` | Deterministic agent used when attempts are exhausted; its output is marked `degraded`. |
| Budgets | Per run: total attempts, route-backs, LLM calls, tasks. Exceeding one safe-stops the run. |

## Gates

| Gate | Node | Fails when |
|---|---|---|
| `requirements_schema` | requirement_analysis | no testable criteria, malformed ids |
| `no_blocking_questions` | requirement_analysis | open questions marked blocking (raises CLARIFICATION_NEEDED) |
| `task_graph_valid` | planning | malformed or duplicate task ids, unknown criteria, a criterion no task implements, files outside `src/main/**`, too many tasks, or an expanded graph that does not validate (cycles, unknown dependencies) |
| `design_covers_tasks` | design | a planned task has no design, a file marked `modify` does not exist in the baseline or `create` already does |
| `policy_clean` | code, tests, docs | any BLOCK finding (secrets, banned APIs, writes outside `writes`, protected paths, edited migrations, disabled or weakened tests) |
| `compiles` | code tasks | `mvn compile` fails in the workspace |
| `every_ac_has_test` | testing | a criterion has no test id, or a mapped test method does not exist |
| `tests_pass` | build_and_test | compile errors (classified main vs test) or failing tests (with owners) |
| `no_blocking_findings` | code_review | blocking review findings |
| `docs_updated` | documentation | no doc file changed |
| `audit_chain_valid` | release_readiness | the hash chain does not verify |
| `approvals_current` | release_readiness | any approval REQUIRED or STALE |
| `release_criteria_met` | release_readiness | release report is NO_GO |

## Node lifecycle

```
PENDING ─► RUNNING ─► SUCCEEDED
              │  ├──► AWAITING_APPROVAL ─► (approved) apply ─► SUCCEEDED
              │  │                        └ (rejected) FAILED (APPROVAL_REJECTED) ─► retry with the comment as feedback
              │  └──► AWAITING_HUMAN (clarification) ─► answers appended to requirement_source ─► PENDING
              └─► FAILED ─► FailureRouter
SUCCEEDED ─► INVALIDATED (an input hash changed) ─► PENDING (its commit is reverted first)
template / removed task ─► SKIPPED
```

Applying a node's edits happens under the workspace lock, atomically (all edits or none), then
exit gates run against the real workspace, then a checkpoint commit records the node's change.
If an exit gate fails after apply, the edits are discarded.

## Failure routing

The router is a rule table (`failure/FailureRouter.java`). Order of checks:

1. Run attempt budget exhausted → **SAFE_STOP**.
2. Same failure signature seen twice for a rework class (policy, compile, test, review) → **SAFE_STOP** (not converging).
3. By class:

| Failure class | Decision |
|---|---|
| AGENT_OUTPUT_INVALID, AGENT_ERROR, TIMEOUT, GATE_FAILED, PATCH_CONFLICT, POLICY_BLOCKED, APPROVAL_REJECTED | **RETRY_SAME** with feedback while attempts remain, then **FALLBACK** if the node has one, else **SAFE_STOP** |
| CLARIFICATION_NEEDED | **ESCALATE_HUMAN**: pause for answers |
| COMPILE_MAIN (at build) | **ROUTE_BACK** to the code tasks owning the files |
| COMPILE_TEST | **ROUTE_BACK** to testing |
| TEST_FAILURE | **ROUTE_BACK** to the code tasks owning the failing criteria or files |
| REVIEW_BLOCKING | **ROUTE_BACK** to the owning code tasks |
| RECORDING_MISSING, RECORDING_STALE, LLM_CONFIG, BUDGET_EXHAUSTED | **SAFE_STOP** (retrying cannot help: a missing answer, an answer recorded for a different prompt, an authentication or configuration error from the API, or a spent budget) |

AGENT_ERROR covers only transient model errors (timeouts, 408/409/429, 5xx, truncated
answers); those are retried.

Route-back reverts, at once and newest first, the target nodes' commits and those of every code
task built on a target, re-runs them (targets with the failure as feedback), and re-runs
everything downstream. It is limited by the route-back budget.

**Safe stop**: tag the current state `failed-<runId>` (kept for diagnosis), hard-reset the
workspace to the baseline, persist the stop reason, and exit with code 2.

## Human checkpoints

| Kind | When | Bound to |
|---|---|---|
| CHANGE_APPROVAL | Before applying a HIGH-risk proposal (design, schema migrations, build files, file deletions) | hash of the proposal and of its inputs |
| CLARIFICATION | Blocking questions from requirement analysis | the requirement version |
| RELEASE | Always, before release | the proposal and the workspace head |

Decisions come from `human-decisions.yaml` in scripted mode (recorded as
`source: scripted:human-decisions.yaml`), or from a person in manual mode:

```bash
java -jar orchestrator/target/orchestrator.jar run --scenario scenarios/B-brownfield --decisions manual   # exits 3 when paused
java -jar orchestrator/target/orchestrator.jar status runs/<id>
java -jar orchestrator/target/orchestrator.jar approve runs/<id> APR-1 --by alice --comment "ok"
java -jar orchestrator/target/orchestrator.jar reject  runs/<id> APR-1 --by alice --comment "split T2"
java -jar orchestrator/target/orchestrator.jar answer  runs/<id> APR-1 --by alice --answer "Q1=..." --answer "Q2=..."
java -jar orchestrator/target/orchestrator.jar resume  runs/<id>
```

## Dynamic re-planning

When `requirement_source` changes (a clarification answer or an amendment), the requirement
version is bumped and the engine checks every node whose recorded input hashes no longer match:

1. Requirement analysis re-runs. Its new `requirements` invalidates planning, design and
   testing only if the content actually changed.
2. Planning and design re-run. Task slices (`task:<id>`) are recomputed; a code task is
   invalidated only if its own slice changed. New tasks become new nodes; removed tasks are
   rolled back and SKIPPED.
3. A design approval whose proposal hash changed goes STALE and a new approval is requested;
   an identical proposal reuses the existing approval.
4. Invalidated nodes revert their commits before re-running, so the workspace never mixes
   old and new work.

Scenario C shows this on real code: after the amendment, T1 and T2 keep their single attempt,
T3 is added, testing re-runs, and the design approval goes stale. See
[`docs/runs/C-ambiguous/report.md`](runs/C-ambiguous/report.md).

## Execution record

`state.json` holds, per run: workflow id, requirement version, status, stop reason, baseline
commit, release tag, counters, applied amendments, the expanded graph, approvals, and per node:
task id, agent, dependencies, status, attempts, retry count, LLM calls, input and output
references (`name@vN#hash`), approval status and id, applied commit, changed files, last
failure class and message, decisions with rationale, degraded flag, and timestamps.

`audit.jsonl` holds every event (`run_started`, `node_started`, `gate_passed`,
`policy_evaluated`, `approval_requested`, `approval_decided`, `checkpoint`, `node_failed`,
`route_decision`, `rollback`, `node_invalidated`, `requirement_changed`, `decision`,
`llm_call`, `safe_stop`, `run_completed`, ...). Each event carries the previous event's hash,
so editing or deleting any line breaks verification (`orchestrator verify <run>`).
