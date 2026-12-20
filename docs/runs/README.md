# Recorded scenario runs (execution evidence)

These are the outputs of `scripts/run-scenarios.sh`, committed so they can be reviewed without
running anything. Agents ran in replay mode from the scenario cassettes (all marked
`provenance: authored-offline`, so these are hand-authored agent answers, not model output; each
console.txt says so on its second line); every build and test run was a real Maven execution of the
url-shortener in an isolated git workspace. The workspace itself is not committed;
`release.patch` holds the released change.

| Run | Outcome | Node runs | Success rate | Retries / route-backs | Rollbacks | Re-planned nodes | Approvals / stale | MTTR | End-to-end | Final test run |
|---|---|---|---|---|---|---|---|---|---|---|
| [A-greenfield](A-greenfield/report.md) | COMPLETED | 11 | 100.0% | 0 / 0 | 0 | 0 | 1 / 0 | n/a | 18.0 s | 59 run, 0 failed |
| [B-brownfield](B-brownfield/report.md) | COMPLETED | 14 | 85.7% | 1 / 1 | 1 | 0 | 4 / 0 | 12.7 s | 28.9 s | 58 run, 0 failed |
| [B-brownfield-persistent-defect](B-brownfield-persistent-defect/report.md) | SAFE_STOPPED | 11 | 72.7% | 1 / 1 | 2 | 0 | 3 / 0 | n/a | 29.4 s | n/a (stopped before release) |
| [C-ambiguous](C-ambiguous/report.md) | COMPLETED | 17 | 94.1% | 0 / 0 | 1 | 4 | 4 / 1 | n/a | 20.0 s | 61 run, 0 failed |

MTTR is n/a when nothing failed, or when the failure was never recovered (the safe-stop run).

Each folder holds:

- `console.txt`: what the CLI printed (paths shown relative to `runs/`).
- `report.md`: execution record, human checkpoints, metrics and the release decision.
- `state.json`: the persisted execution record (statuses, attempts, inputs/outputs, approvals, decisions).
- `audit.jsonl`: every event, hash-chained. Check it with `java -jar orchestrator/target/orchestrator.jar verify docs/runs/<run>`.
- `metrics.json`: metrics recomputed from the audit log only.
- `artifacts/`: every versioned artifact (requirements, plan, design, task slices, test report, review, release report).
- `release.patch`: the diff released against the baseline (completed runs only).

The B-brownfield runs inject faults on purpose: T2's first answer carries a defect so the
retry/route-back path is exercised, and `--fault persistent-defect` keeps the defect in every
answer so the run must safe-stop. The console's `note:` line says this.

Live recordings (real model output, `--mode record`) go to `live/` in this folder once they
are made with `scripts/record-live.ps1` or `scripts/record-live.sh`; see docs/SETUP.md.
