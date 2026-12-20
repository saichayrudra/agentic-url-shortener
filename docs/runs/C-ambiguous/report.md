# Run C-ambiguous

| Field | Value |
|---|---|
| Scenario | C-ambiguous |
| Workflow | sdlc-url-shortener@v1 |
| Outcome | COMPLETED |
| Agent mode | replay |
| Human decisions | scripted |
| Requirement version | 3 |
| Release tag | `release-C-ambiguous` |
| Audit chain | valid |

## Metrics (computed from audit.jsonl)

| Metric | Value |
|---|---|
| Node executions | 17 |
| Success rate | 94.1% |
| Retry rate | 0.0% (0 retries, 0 route-backs) |
| Rollback rate | 5.9% (1 rollbacks) |
| Re-planned nodes | 4 |
| Incidents / recovered | 0 / 0 |
| MTTR | n/a (nothing to recover) |
| End-to-end latency | 19953 ms (19939 ms excluding 14 ms of human wait) |
| Approvals requested / stale | 4 / 1 |
| LLM calls | 13 (0 in, 0 out tokens) |

## Execution record

| Node | Task | Agent | Status | Attempts | Retries | Approval | Depends on | Outputs | Last failure |
|---|---|---|---|---|---|---|---|---|---|
| requirement_analysis |  | requirement-analysis | SUCCEEDED | 3 | 0 | NOT_REQUIRED |  | requirements@v2#216ae6ebd7b0 | CLARIFICATION_NEEDED |
| codebase_scan |  | codebase-scan | SUCCEEDED | 1 | 0 | NOT_REQUIRED |  | codebase_index@v1#bcd9eceeac72 |  |
| planning |  | planning | SUCCEEDED | 2 | 0 | NOT_REQUIRED | requirement_analysis, codebase_scan | task_plan@v2#4bfc37ba4507 |  |
| design |  | architecture | SUCCEEDED | 2 | 0 | APPROVED APR-3 | planning | design@v2#3d6d61e4429f |  |
| code_generation |  | code-generation | SKIPPED | 0 | 0 | NOT_REQUIRED | design |  |  |
| testing |  | testing | SUCCEEDED | 2 | 0 | NOT_REQUIRED | design | test_plan@v2#03512186bab2 |  |
| build_and_test |  | build-test | SUCCEEDED | 1 | 0 | NOT_REQUIRED | testing, code_generation:T1, code_generation:T2, code_generation:T3 | test_report@v1#b41b539634c4 |  |
| code_review |  | code-review | SUCCEEDED | 1 | 0 | NOT_REQUIRED | build_and_test | review@v1#ea8d0358c1a9 |  |
| documentation |  | documentation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | build_and_test | docs_changes@v1#bb4bc66c19cc |  |
| release_readiness |  | release-readiness | SUCCEEDED | 1 | 0 | APPROVED APR-4 | code_review, documentation | release_report@v1#e961d0d7c3aa |  |
| code_generation:T1 | T1 | code-generation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design | code_changes:T1@v1#b34d16e086b9 |  |
| code_generation:T2 | T2 | code-generation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design, code_generation:T1 | code_changes:T2@v1#c154beec89c4 |  |
| code_generation:T3 | T3 | code-generation | SUCCEEDED | 1 | 0 | NOT_REQUIRED | design, code_generation:T2 | code_changes:T3@v1#d06e68c7fd75 |  |

## Human checkpoints

| Id | Node | Kind | Status | Risk | By | Comment |
|---|---|---|---|---|---|---|
| APR-1 | requirement_analysis | CLARIFICATION | ANSWERED |  | security-lead | {Q1=Block known-bad destination domains when a link is created. No warning pages and no calls to external reputation services., Q2=A denylist in application configuration (shortener.denylist.domains), maintained by the security team. A listed domain also blocks its subdomains., Q3=Only new links for now. Existing links are out of scope.} |
| APR-2 | design | CHANGE_APPROVAL | STALE | HIGH | security-lead | Denylist at creation only, as clarified. |
| APR-3 | design | CHANGE_APPROVAL | APPROVED | HIGH | security-lead | Re-approved after the amendment: redirect-time check added as T3. |
| APR-4 | release_readiness | RELEASE | APPROVED | HIGH | release-manager | GO; denylist starts empty in production config until security provides the list. |

## Release readiness: GO

- [x] all-stages-succeeded: every stage before release succeeded
- [x] tests-green: 61 tests run, 0 failures
- [x] tested-code-is-released-code: only documentation changed after the tested commit
- [x] review-approved: review verdict APPROVE
- [x] no-pending-approvals: no approvals waiting
- [x] approvals-current: every high-impact change was approved as applied
- [x] audit-chain-valid: 161 events, chain intact
- [x] docs-not-degraded: docs written

Files: `state.json` (execution record), `audit.jsonl` (hash-chained events), `metrics.json`, `artifacts/` (every versioned artifact), `release.patch` (when released).
