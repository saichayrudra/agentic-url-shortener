# Run B-brownfield

| Field | Value |
|---|---|
| Scenario | B-brownfield |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | COMPLETED |
| Agent mode | replay |
| Human decisions | scripted |
| Requirement version | 1 |
| Release tag | `release-B-brownfield` |
| Audit chain | valid |

## Metrics (computed from audit.jsonl)

| Metric | Value |
|---|---|
| Node executions | 14 |
| Success rate | 85.7% |
| Retry rate | 14.3% (1 retries, 1 route-backs) |
| Rollback rate | 7.1% (1 rollbacks) |
| Re-planned nodes | 0 |
| Incidents / recovered | 1 / 1 |
| MTTR | 12501 ms |
| End-to-end latency | 28382 ms (28370 ms excluding 12 ms of human wait) |
| Approvals requested / stale | 4 / 0 |
| LLM calls | 9 (0 in, 0 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | requirements@v1#5a03a2afaed0 |  |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#bcd9eceeac72 |  |
| planning |  | planning | SUCCEEDED | 1 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v1#835f5b910574 |  |
| design |  | architecture | SUCCEEDED | 2 | 1 | APPROVED APR-2 | planning | design@v1#8dae603ba738 | APPROVAL_REJECTED |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design | test_plan@v1#d39bcdabf09b |  |
| build_and_test |  | build-test | SUCCEEDED | 2 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2 | test_report@v1#8a8b4304f98a | TEST_FAILURE |
| code_review |  | code-review | SUCCEEDED | 1 | 0 | NOT_REQUIRED | build_and_test | review@v1#e59ab598dbe7 |  |
| documentation |  | documentation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | build_and_test | docs_changes@v1#bc28d47e1b72 |  |
| release_readiness |  | release-readiness | SUCCEEDED | 1 | 0 | APPROVED APR-4 | code_review, documentation | release_report@v1#dd392a90e15e |  |
| code_generation:T1 | T1 | code-generation | SUCCEEDED | 1 | 0 | APPROVED APR-3 | design | code_changes:T1@v1#87b11ce038dd |  |
| code_generation:T2 | T2 | code-generation | SUCCEEDED | 2 | 0 | NOT_REQUIRED | design, code_generation:T1 | code_changes:T2@v2#ceab757fbf50 |  |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | design | CHANGE_APPROVAL | REJECTED | HIGH | tech-lead | Out of scope: no history table and no new entity. Add a nullable updated_at column on links and keep the change minimal. |
| APR-2 | design | CHANGE_APPROVAL | APPROVED | HIGH | tech-lead | Minimal schema change, cache eviction called out. Approved. |
| APR-3 | code_generation:T1 | CHANGE_APPROVAL | APPROVED | HIGH | dba | V3 is additive and nullable; safe for online migration. |
| APR-4 | release_readiness | RELEASE | APPROVED | HIGH | release-manager | Regression suite green after the cache fix. |

## Incidents

| Node | Failure | Opened | Recovered | Time to recover |
|---|---|---|---|---|
| build_and_test | TEST_FAILURE | 2026-12-19T03:09:04.641530061Z | 2026-12-19T03:09:17.142460295Z | 12501 ms |

## Release readiness: GO

- [x] all-stages-succeeded: every stage before release succeeded
- [x] tests-green: 58 tests run, 0 failures
- [x] tested-code-is-released-code: only documentation changed after the tested commit
- [x] review-approved: review verdict APPROVE
- [x] no-pending-approvals: no approvals waiting
- [x] approvals-current: every high-impact change was approved as applied
- [x] audit-chain-valid: 127 events, chain intact
- [x] docs-not-degraded: docs written

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
