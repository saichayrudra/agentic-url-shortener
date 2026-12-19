# Recorded scenario runs (execution evidence)

These are the outputs of `scripts/run-scenarios.sh`, committed so they can be reviewed without
running anything. Agents ran in replay mode from the scenario cassettes (all marked
`provenance: authored-offline`); every build and test run was a real Maven execution of the
url-shortener in an isolated git workspace. The workspace itself is not committed;
`release.patch` holds the released change.

| Run | Outcome | Node runs | Success rate | Retries / route-backs | Rollbacks | Re-planned nodes | Approvals / stale | MTTR | End-to-end | Final test run |
|---|---|---|---|---|---|---|---|---|---|---|
| [A-greenfield](A-greenfield/report.md) | COMPLETED | 11 | 100.0% | 0 / 0 | 0 | 0 | 1 / 0 | n/a | 15.6 s | 57 run, 0 failed |
| [B-brownfield](B-brownfield/report.md) | COMPLETED | 14 | 85.7% | 1 / 1 | 1 | 0 | 4 / 0 | 11.8 s | 26.5 s | 56 run, 0 failed |
| [B-brownfield-persistent-defect](B-brownfield-persistent-defect/report.md) | SAFE_STOPPED | 11 | 72.7% | 1 / 1 | 2 | 0 | 3 / 0 | n/a | 27.3 s | n/a (stopped before release) |
| [C-ambiguous](C-ambiguous/report.md) | COMPLETED | 17 | 94.1% | 0 / 0 | 1 | 4 | 4 / 1 | n/a | 20.9 s | 59 run, 0 failed |

MTTR is n/a when nothing failed, or when the failure was never recovered (the safe-stop run).

Each folder holds:

- `console.txt`: what the CLI printed.
- `report.md`: execution record, human checkpoints, metrics and the release decision.
- `state.json`: the persisted execution record (statuses, attempts, inputs/outputs, approvals, decisions).
- `audit.jsonl`: every event, hash-chained. Check it with `java -jar orchestrator/target/orchestrator.jar verify docs/runs/<run>`.
- `metrics.json`: metrics recomputed from the audit log only.
- `artifacts/`: every versioned artifact (requirements, plan, design, task slices, test report, review, release report).
- `release.patch`: the diff released against the baseline (completed runs only).
