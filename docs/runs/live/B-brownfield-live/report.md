# Run B-brownfield-live

| Field | Value |
|---|---|
| Scenario | B-brownfield |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | SAFE_STOPPED (node 'code_generation:T2' failed 2 times and has no fallback) |
| Agent mode | record |
| Human decisions | scripted |
| Requirement version | 2 |
| Release tag | none |
| Audit chain | valid |

## Metrics (computed from audit.jsonl)

| Metric | Value |
|---|---|
| Node executions | 10 |
| Success rate | 40.0% |
| Retry rate | 20.0% (2 retries, 0 route-backs) |
| Rollback rate | 10.0% (1 rollbacks) |
| Re-planned nodes | 0 |
| Incidents / recovered | 2 / 1 |
| MTTR | 63027 ms |
| End-to-end latency | 328543 ms (288068 ms excluding 40475 ms of human wait) |
| Approvals requested / stale | 1 / 0 |
| LLM calls | 6 (21768 in, 19013 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 2 | 0 | NOT_REQUIRED |  | requirements@v1#a09409dea674 | CLARIFICATION_NEEDED |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#bcd9eceeac72 |  |
| planning |  | planning | SUCCEEDED | 1 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v1#49f8dfeab3dd |  |
| design |  | architecture | SUCCEEDED | 2 | 1 | NOT_REQUIRED | planning | design@v1#3bcf6320c9b4 | AGENT_ERROR |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | RUNNING | 1 | 0 | NOT_REQUIRED | design |  |  |
| build_and_test |  | build-test | PENDING | 0 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2 |  |  |
| code_review |  | code-review | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| documentation |  | documentation | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| release_readiness |  | release-readiness | PENDING | 0 | 0 | NOT_REQUIRED | code_review, documentation |  |  |
| code_generation:T1 | T1 | code-generation | RUNNING | 1 | 0 | NOT_REQUIRED | design |  |  |
| code_generation:T2 | T2 | code-generation | FAILED | 2 | 1 | NOT_REQUIRED | design |  | AGENT_OUTPUT_INVALID |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | requirement_analysis | CLARIFICATION | ANSWERED |  | chaitanya | {Q1=Not applicable: redirects already use 302 without long-lived caching. If any redirect uses 301, switch it to 302 with Cache-Control: no-store so destination changes take effect immediately} |

## Incidents

| Node | Failure | Opened | Recovered | Time to recover |
|---|---|---|---|---|
| design | AGENT_ERROR | 2026-12-19T04:14:00.560785700Z | 2026-12-19T04:15:03.587156600Z | 63027 ms |
| code_generation:T2 | AGENT_OUTPUT_INVALID | 2026-12-19T04:15:13.637794200Z | not recovered |  |

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
