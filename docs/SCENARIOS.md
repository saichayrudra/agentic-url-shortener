# Demonstration scenarios

Each scenario folder under [`scenarios/`](../scenarios) has a `scenario.yaml`, the requirement
as a person would write it (`requirement.md`), scripted human decisions
(`human-decisions.yaml`), and the agents' recorded answers (`cassettes/<node>/<call>.json`).
Recorded runs with full evidence are in [`docs/runs/`](runs/README.md).

**About the recordings.** No API key was available, so the agent answers were written offline
and are labelled `provenance: authored-offline` in every cassette and in every `llm_call`
audit event. They are realistic outputs, including realistic mistakes, chosen to exercise the
engine. Everything around them is real: gates, policy checks, approvals, git checkpoints and
rollbacks, re-planning, and every compile and test run is a real Maven build of the
url-shortener. Running with `--mode live` replaces the recordings with the model, and
`scripts/record-live.ps1` / `scripts/record-live.sh` records all three live (see
[SETUP.md](SETUP.md#live-and-record-modes)). A and B have been run live; see
[docs/runs/live](runs/live/README.md) for what the model did differently and why each live run
stopped safely.

**Injected faults.** Two of the runs contain deliberate defects, labelled as such in
`scenario.yaml` and on the third line of each console log:

| Run | Injected fault | Purpose |
|---|---|---|
| B-brownfield | T2's first authored answer omits the redirect cache eviction | exercise regression detection, route-back and rollback |
| B-brownfield-persistent-defect (`--fault persistent-defect`) | T2's second answer repeats the defect | exercise convergence detection and safe stop |

Scenarios A and C contain no injected faults.

## A. Greenfield: bulk link creation

**Request:** "create many short links in one call ... one bad row should not stop the others
... must not become a way around the existing abuse protections."

| Stage | What happened | Evidence |
|---|---|---|
| Requirement analysis | 4 testable criteria; one non-blocking question (rate-limit accounting) answered with a documented default | `artifacts/requirements` |
| Planning | T1 service and types; T2 endpoint and rate-limit coverage, depends on T1 | `artifacts/task_plan`, `graph_expanded` event |
| Design | MEDIUM risk (additive API), so no change approval required by policy | `artifacts/design` |
| Implementation and tests | T1 then T2 (sequential by dependency) in parallel with the testing stage; each code task passed `policy_clean` and a real `mvn compile` | `checkpoint` events |
| Build and test | 59 tests, 0 failures (55 existing + 4 new) | `artifacts/test_report` |
| Review, docs, release | review APPROVE (every criterion mapped to a passing test); README and a usage guide; GO; human RELEASE approval | `report.md`, `release.patch` |

Run: [`docs/runs/A-greenfield`](runs/A-greenfield/report.md)

## B. Brownfield: change a link's destination

**Request:** let an administrator re-point an existing short link; visitors must see the new
destination immediately; show when a link was last changed.

| Stage | What happened |
|---|---|
| Repository analysis | `codebase_scan` indexed 48 files, 5 endpoints, 33 test methods (methods annotated `@Test` or `@ParameterizedTest`; surefire counts each parameterized case, hence 55 tests run); design merged its impact list with 5 call sites computed from the code (`impact.computedCallers`). |
| Design, rejected | First design added a history table and entity. Risk HIGH (schema change), so it needed approval; the tech lead **rejected** it: "no history table ... keep the change minimal". |
| Design, revised | The comment went back to the architect as feedback; the second design (nullable `updated_at`, evict-after-commit) was approved. |
| Migration approval | T1 creates `V3__add_link_updated_at.sql`; the policy engine rates schema changes HIGH, so a human (dba) approved it before it was applied. |
| Regression caught (injected fault) | T2's first attempt forgot to evict the redirect cache. The real test suite failed: `redirectUsesTheNewDestinationImmediately: expected <.../after> but was <.../before>`. |
| Route-back and rollback | The router mapped the failing test's criterion (AC2) to T2, reverted T2's commit, and re-ran T2 with the failure as feedback. T1 was not touched. |
| Recovery | Second attempt evicts after commit; 58 tests pass; review APPROVE; docs; GO. MTTR is measured from the failure to the green build. |

Run: [`docs/runs/B-brownfield`](runs/B-brownfield/report.md)

**Fault overlay `persistent-defect`:** the second attempt "fixes" the wrong thing, so the same
test fails with the same signature. The router detects non-convergence and **safe-stops**: the
failed state is kept as tag `failed-<run>`, the workspace is reset to the baseline, nothing is
released, exit code 2. Run: [`docs/runs/B-brownfield-persistent-defect`](runs/B-brownfield-persistent-defect/report.md)

## C. Ambiguous: "make the links safer"

| Stage | What happened |
|---|---|
| Ambiguity detected | Requirement analysis listed assumptions, three risks and three **blocking** questions (mechanism, source of the list, new vs existing links). `no_blocking_questions` failed with CLARIFICATION_NEEDED and the graph paused. No planning or code ran. |
| Clarification | The security lead answered: denylist of domains in configuration, subdomains included, new links only. Answers were appended to the requirement (v2). |
| Within approved bounds | Analysis v2 produced two criteria strictly inside the answers and listed the rest as out of scope. Design (security control, HIGH) was approved; T1 (matcher) and T2 (check on create) were implemented; tests written in parallel. |
| Amendment | After the code tasks finished, the product owner amended the scope: existing links to denylisted domains must stop redirecting (v3). |
| Selective re-plan | Analysis, planning, design and testing were invalidated (their inputs changed). The plan kept T1 and T2 byte-identical and added T3; their slices did not change, so **T1 and T2 were not re-run**. T3 became a new graph node. Testing's commit was reverted and it re-ran with the new criterion. |
| Stale approval | The new design differs from the approved one, so the approval went **STALE** and a new approval was requested and given. |
| Result | 61 tests pass; GO; human RELEASE approval. |

Run: [`docs/runs/C-ambiguous`](runs/C-ambiguous/report.md)

## Re-running

```bash
scripts/run-scenarios.sh                       # all of the above, into ./runs
cd orchestrator && mvn test -Pscenarios        # the same, as assertions
```

To drive the human checkpoints yourself, add `--decisions manual` to a `run` command and use
`status`, `approve`, `reject`, `answer` and `resume`, or add `--interactive --by NAME` to
answer and approve at the console as the run reaches each checkpoint (see [SETUP.md](SETUP.md)).
