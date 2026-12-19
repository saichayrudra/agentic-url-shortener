# Run A-greenfield-live

| Field | Value |
|---|---|
| Scenario | A-greenfield |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | SAFE_STOPPED (node 'testing' failed 2 times and has no fallback) |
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
| Rollback rate | 10.0% (1 rollbacks) |
| Re-planned nodes | 0 |
| Incidents / recovered | 2 / 1 |
| MTTR | 68177 ms |
| End-to-end latency | 1211119 ms (888865 ms excluding 322254 ms of human wait) |
| Approvals requested / stale | 1 / 0 |
| LLM calls | 6 (28704 in, 33553 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 2 | 0 | NOT_REQUIRED |  | requirements@v1#3d7562550699 | CLARIFICATION_NEEDED |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#bcd9eceeac72 |  |
| planning |  | planning | SUCCEEDED | 1 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v1#95f67f9c1ccc |  |
| design |  | architecture | SUCCEEDED | 2 | 1 | NOT_REQUIRED | planning | design@v1#4a4e837b3128 | AGENT_ERROR |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | FAILED | 2 | 1 | NOT_REQUIRED | design |  | AGENT_ERROR |
| build_and_test |  | build-test | PENDING | 0 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2 |  |  |
| code_review |  | code-review | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| documentation |  | documentation | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| release_readiness |  | release-readiness | PENDING | 0 | 0 | NOT_REQUIRED | code_review, documentation |  |  |
| code_generation:T1 | T1 | code-generation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design | code_changes:T1@v1#7e3a8becb763 |  |
| code_generation:T2 | T2 | code-generation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design, code_generation:T1 | code_changes:T2@v1#db632c04dbe8 |  |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | requirement_analysis | CLARIFICATION | ANSWERED |  | chaitanya | {Q1=Each created item uses one unit of the same quota as single-link creation, so k links in bulk cost the same as k single calls, Q2=Process items in order, create until the quota is exhausted, then mark the remaining items as failed with the rate-limit error code; the response is still HTTP 200.} |

## Incidents

| Node | Failure | Opened | Recovered | Time to recover |
|---|---|---|---|---|
| design | AGENT_ERROR | 2026-12-19T03:59:00.215565700Z | 2026-12-19T04:00:08.392077700Z | 68177 ms |
| testing | AGENT_ERROR | 2026-12-19T04:06:04.136751200Z | not recovered |  |

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
