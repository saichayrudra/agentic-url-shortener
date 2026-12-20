# Run B-brownfield-persistent-defect

| Field | Value |
|---|---|
| Scenario | B-brownfield |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | SAFE_STOPPED (the same failure happened 2 times; rework is not converging) |
| Agent mode | replay, fault overlay `persistent-defect` |
| Human decisions | scripted |
| Requirement version | 1 |
| Release tag | none |
| Audit chain | valid |

## Metrics (computed from audit.jsonl)

| Metric | Value |
|---|---|
| Node executions | 11 |
| Success rate | 72.7% |
| Retry rate | 18.2% (1 retries, 1 route-backs) |
| Rollback rate | 18.2% (2 rollbacks) |
| Re-planned nodes | 0 |
| Incidents / recovered | 1 / 0 |
| MTTR | n/a (nothing to recover) |
| End-to-end latency | 29417 ms (29407 ms excluding 10 ms of human wait) |
| Approvals requested / stale | 3 / 0 |
| LLM calls | 8 (0 in, 0 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | requirements@v1#5a03a2afaed0 |  |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#bcd9eceeac72 |  |
| planning |  | planning | SUCCEEDED | 1 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v1#835f5b910574 |  |
| design |  | architecture | SUCCEEDED | 2 | 1 | APPROVED APR-2 | planning | design@v1#8dae603ba738 | APPROVAL_REJECTED |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design | test_plan@v1#d39bcdabf09b |  |
| build_and_test |  | build-test | FAILED | 2 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2 |  | TEST_FAILURE |
| code_review |  | code-review | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| documentation |  | documentation | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| release_readiness |  | release-readiness | PENDING | 0 | 0 | NOT_REQUIRED | code_review, documentation |  |  |
| code_generation:T1 | T1 | code-generation | SUCCEEDED | 1 | 0 | APPROVED APR-3 | design | code_changes:T1@v1#87b11ce038dd |  |
| code_generation:T2 | T2 | code-generation | SUCCEEDED | 2 | 0 | NOT_REQUIRED | design, code_generation:T1 | code_changes:T2@v2#0f67d05200e3 |  |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | design | CHANGE_APPROVAL | REJECTED | HIGH | tech-lead | Out of scope: no history table and no new entity. Add a nullable updated_at column on links and keep the change minimal. |
| APR-2 | design | CHANGE_APPROVAL | APPROVED | HIGH | tech-lead | Minimal schema change, cache eviction called out. Approved. |
| APR-3 | code_generation:T1 | CHANGE_APPROVAL | APPROVED | HIGH | dba | V3 is additive and nullable; safe for online migration. |

## Incidents

| Node | Failure | Opened | Recovered | Time to recover |
|---|---|---|---|---|
| build_and_test | TEST_FAILURE | 2026-12-20T00:28:45.318315040Z | not recovered |  |

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
