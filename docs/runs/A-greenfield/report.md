# Run A-greenfield

| Field | Value |
|---|---|
| Scenario | A-greenfield |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | COMPLETED |
| Agent mode | replay |
| Human decisions | scripted |
| Requirement version | 1 |
| Release tag | `release-A-greenfield` |
| Audit chain | valid |

## Metrics (computed from audit.jsonl)

| Metric | Value |
|---|---|
| Node executions | 11 |
| Success rate | 100.0% |
| Retry rate | 0.0% (0 retries, 0 route-backs) |
| Rollback rate | 0.0% (0 rollbacks) |
| Re-planned nodes | 0 |
| Incidents / recovered | 0 / 0 |
| MTTR | n/a (nothing to recover) |
| End-to-end latency | 15602 ms (15595 ms excluding 7 ms of human wait) |
| Approvals requested / stale | 1 / 0 |
| LLM calls | 7 (0 in, 0 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | requirements@v1#e6e87211798c |  |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#b4d60ff9143e |  |
| planning |  | planning | SUCCEEDED | 1 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v1#10dd23f4ed93 |  |
| design |  | architecture | SUCCEEDED | 1 | 0 | NOT_REQUIRED | planning | design@v1#a65575efd232 |  |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design | test_plan@v1#031545629651 |  |
| build_and_test |  | build-test | SUCCEEDED | 1 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2 | test_report@v1#cf8141fb6396 |  |
| code_review |  | code-review | SUCCEEDED | 1 | 0 | NOT_REQUIRED | build_and_test | review@v1#a0412a807d1e |  |
| documentation |  | documentation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | build_and_test | docs_changes@v1#f366709212b2 |  |
| release_readiness |  | release-readiness | SUCCEEDED | 1 | 0 | APPROVED APR-1 | code_review, documentation | release_report@v1#7838e0c1673e |  |
| code_generation:T1 | T1 | code-generation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design | code_changes:T1@v1#5e99f6ef5c23 |  |
| code_generation:T2 | T2 | code-generation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design, code_generation:T1 | code_changes:T2@v1#f8d7dfa77962 |  |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | release_readiness | RELEASE | APPROVED | HIGH | release-manager | GO report reviewed; tests and audit chain verified |

## Release readiness: GO

- [x] all-stages-succeeded: every stage before release succeeded
- [x] tests-green: 57 tests run, 0 failures
- [x] tested-code-is-released-code: only documentation changed after the tested commit
- [x] review-approved: review verdict APPROVE
- [x] no-pending-approvals: no approvals waiting
- [x] approvals-current: every high-impact change was approved as applied
- [x] audit-chain-valid: 92 events, chain intact
- [x] docs-not-degraded: docs written

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
