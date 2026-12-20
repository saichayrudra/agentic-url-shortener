# Run B-brownfield-live-2

| Field | Value |
|---|---|
| Scenario | B-brownfield |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | SAFE_STOPPED (node 'code_generation:T3' failed 2 times and has no fallback) |
| Agent mode | record |
| Human decisions | scripted |
| Requirement version | 2 |
| Release tag | none |
| Audit chain | valid |

## Metrics (computed from audit.jsonl)

| Metric | Value |
|---|---|
| Node executions | 16 |
| Success rate | 56.3% |
| Retry rate | 31.3% (2 retries, 3 route-backs) |
| Rollback rate | 18.8% (3 rollbacks) |
| Re-planned nodes | 0 |
| Incidents / recovered | 4 / 2 |
| MTTR | 382086 ms |
| End-to-end latency | 1474367 ms (710957 ms excluding 763410 ms of human wait) |
| Approvals requested / stale | 4 / 2 |
| LLM calls | 13 (89551 in, 102740 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 2 | 0 | NOT_REQUIRED |  | requirements@v1#747334f0e932 | CLARIFICATION_NEEDED |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#bcd9eceeac72 |  |
| planning |  | planning | SUCCEEDED | 1 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v1#e561e88c5ac0 |  |
| design |  | architecture | SUCCEEDED | 1 | 0 | NOT_REQUIRED | planning | design@v1#aedcedeec0cf |  |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | SUCCEEDED | 2 | 0 | NOT_REQUIRED | design | test_plan@v2#044c785267ed |  |
| build_and_test |  | build-test | PENDING | 2 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2, code_generation:T3 |  | TEST_FAILURE |
| code_review |  | code-review | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| documentation |  | documentation | PENDING | 0 | 0 | NOT_REQUIRED | build_and_test |  |  |
| release_readiness |  | release-readiness | PENDING | 0 | 0 | NOT_REQUIRED | code_review, documentation |  |  |
| code_generation:T1 | T1 | code-generation | AWAITING_APPROVAL | 3 | 1 | REQUIRED APR-4 | design | code_changes:T1@v1#4da8b32ede50 | PATCH_CONFLICT |
| code_generation:T2 | T2 | code-generation | PENDING | 2 | 1 | NOT_REQUIRED | design, code_generation:T1 | code_changes:T2@v1#c29ad76365d2 | AGENT_OUTPUT_INVALID |
| code_generation:T3 | T3 | code-generation | FAILED | 2 | 0 | NOT_REQUIRED | design | code_changes:T3@v1#be5d4241a136 | COMPILE_MAIN |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | requirement_analysis | CLARIFICATION | ANSWERED |  | chaitanya | {Q1=Allow the update; the link stays deactivated and continues not to redirect until it is reactivated separately., Q3=Not applicable: redirects already use 302 without long-lived caching. If any redirect uses 301, switch it to 302 with Cache-Control: no-store so destination changes take effect immediately.} |
| APR-2 | code_generation:T1 | CHANGE_APPROVAL | STALE | HIGH | dba | V3 is additive and nullable; safe for online migration. |
| APR-3 | code_generation:T1 | CHANGE_APPROVAL | STALE | HIGH | chaitanya | Reviewed proposal; scope limited to destination update, tests and review still gate release. |
| APR-4 | code_generation:T1 | CHANGE_APPROVAL | PENDING | HIGH |  |  |

## Incidents

| Node | Failure | Opened | Recovered | Time to recover |
|---|---|---|---|---|
| code_generation:T1 | PATCH_CONFLICT | 2026-12-19T23:54:33.104292Z | 2026-12-20T00:06:31.770449300Z | 718666 ms |
| code_generation:T2 | AGENT_OUTPUT_INVALID | 2026-12-20T00:07:00.613051300Z | 2026-12-20T00:07:46.119032900Z | 45506 ms |
| build_and_test | COMPILE_TEST | 2026-12-20T00:08:07.236872200Z | not recovered |  |
| code_generation:T3 | COMPILE_MAIN | 2026-12-20T00:13:59.974408700Z | not recovered |  |

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
