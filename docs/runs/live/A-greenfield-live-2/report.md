# Run A-greenfield-live-2

| Field | Value |
|---|---|
| Scenario | A-greenfield |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | SAFE_STOPPED (LLM_CONFIG cannot be fixed by retrying) |
| Agent mode | record |
| Human decisions | scripted |
| Requirement version | 2 |
| Release tag | none |
| Audit chain | valid |

## Metrics (computed from audit.jsonl)

| Metric | Value |
|---|---|
| Node executions | 10 |
| Success rate | 60.0% |
| Retry rate | 20.0% (2 retries, 0 route-backs) |
| Rollback rate | 20.0% (2 rollbacks) |
| Re-planned nodes | 0 |
| Incidents / recovered | 2 / 1 |
| MTTR | 100609 ms |
| End-to-end latency | 589941 ms (505895 ms excluding 84046 ms of human wait) |
| Approvals requested / stale | 1 / 0 |
| LLM calls | 8 (53981 in, 81461 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 2 | 0 | NOT_REQUIRED |  | requirements@v1#e411f7fea1fb | CLARIFICATION_NEEDED |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#bcd9eceeac72 |  |
| planning |  | planning | SUCCEEDED | 1 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v1#a348d3bf0d8c |  |
| design |  | architecture | SUCCEEDED | 1 | 0 | NOT_REQUIRED | planning | design@v1#639f0e5467c9 |  |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design | test_plan@v1#f06dc4596596 |  |
| build_and_test |  | build-test | PENDING | 0 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2 |  |  |
| code_review |  | code-review | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| documentation |  | documentation | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| release_readiness |  | release-readiness | PENDING | 0 | 0 | NOT_REQUIRED | code_review, documentation |  |  |
| code_generation:T1 | T1 | code-generation | SUCCEEDED | 2 | 1 | NOT_REQUIRED | design | code_changes:T1@v1#190c053a2e44 | PATCH_CONFLICT |
| code_generation:T2 | T2 | code-generation | FAILED | 2 | 1 | NOT_REQUIRED | design, code_generation:T1 |  | LLM_CONFIG |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | requirement_analysis | CLARIFICATION | ANSWERED |  | chaitanya | {Q1=Create items in index order until the quota is used up, then mark each remaining item as failed with the same rate-limit error code the single endpoint uses; the response stays HTTP 200.} |

## Incidents

| Node | Failure | Opened | Recovered | Time to recover |
|---|---|---|---|---|
| code_generation:T1 | PATCH_CONFLICT | 2026-12-19T21:19:24.898805700Z | 2026-12-19T21:21:05.507072Z | 100609 ms |
| code_generation:T2 | COMPILE_MAIN | 2026-12-19T21:22:05.104796600Z | not recovered |  |

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
