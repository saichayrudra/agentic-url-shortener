# Agentic software engineering system: URL shortener

A graph-based, governed orchestrator that takes a software requirement through eight
specialised agents (requirement analysis, planning, architecture, code generation, testing,
code review, documentation, release readiness) to a verified, reviewable change, plus the
production-style URL shortener service it builds on.

- **`url-shortener/`**: Spring Boot 4.2 / Java 21 service. Short links with custom aliases,
  URL validation (open-redirect and internal-network protection), expiry and deactivation,
  click analytics, per-client rate limiting, problem+json errors. [API](url-shortener/README.md)
- **`orchestrator/`**: Java 21 engine. YAML dependency graph with entry and exit gates,
  parallel waves and joins, per-task expansion, human approvals bound to content hashes,
  bounded retries, route-back, fallback, git-based rollback and safe stop, policy guardrails,
  hash-chained audit log, metrics, and selective re-planning.
- **`scenarios/`**: A greenfield, B brownfield, C ambiguous (plus a safe-stop fault), with
  execution evidence in [`docs/runs/`](docs/runs/README.md) and live-model runs of A and B in
  [`docs/runs/live/`](docs/runs/live/README.md).
- **`scripts/`**: `run-scenarios.sh` (everything, offline) and `record-live.ps1` /
  `record-live.sh` (record the scenarios against the Anthropic API).

## Quick start

```bash
scripts/run-scenarios.sh            # tests, build, run all scenarios, verify audit chains (~2 min)
```

or step by step:

```bash
(cd url-shortener && mvn test && mvn spring-boot:run -Dspring-boot.run.profiles=local)   # the service on :8080
(cd orchestrator && mvn package)                               # engine + 62 tests
java -jar orchestrator/target/orchestrator.jar run --scenario scenarios/B-brownfield
java -jar orchestrator/target/orchestrator.jar run --scenario scenarios/C-ambiguous --decisions manual
```

On Windows (PowerShell), `run-scenarios.sh` needs Git Bash; the step-by-step commands work
as they are, with the `-D` argument quoted:

```powershell
cd url-shortener; mvn test; mvn spring-boot:run "-Dspring-boot.run.profiles=local"; cd ..
cd orchestrator; mvn package; cd ..
java -jar orchestrator\target\orchestrator.jar run --scenario scenarios\B-brownfield
```

Needs JDK 21, Maven 3.9 and git. No database, Docker or API key for the replayed scenarios.
Without the `local` profile the service refuses to start until `SHORTENER_ADMIN_KEY` and
`SHORTENER_VISITOR_SALT` are set. Details: [SETUP](docs/SETUP.md).

## Tests and CI

| Suite | Count | Command |
|---|---|---|
| URL shortener unit and integration tests | 55 | `mvn test` in `url-shortener/` |
| Orchestrator unit and engine tests | 62 | `mvn package` in `orchestrator/` |
| End-to-end scenario runs (real Maven builds inside each run) | 5 | `mvn test -Pscenarios` in `orchestrator/` |

CI runs all three on Ubuntu and on Windows, and verifies every committed audit chain.

## What a run looks like (scenario B)

```
  > design (attempt 1, first)
  ? design needs CHANGE_APPROVAL (APR-1, risk HIGH)
  ✗ design: APPROVAL_REJECTED rejected by tech-lead: Out of scope: no history table ...
  > design (attempt 2, retry)
  ✓ design: risk HIGH, 2 task designs, 5 computed callers
  ? code_generation:T1 needs CHANGE_APPROVAL (APR-3, risk HIGH)        # schema migration
  ✗ build_and_test: TEST_FAILURE 1 test(s) failed: | ...UpdateLinkApiIntegrationTest#redirectUsesTheNewDestinationImmediately ...
    -> ROUTE_BACK [code_generation:T2] (test.failure)
  ↶ rolled back code_generation:T2 (route_back)
  ✓ code_generation:T2: Evict the redirect cache entry after the update is committed
  ✓ build_and_test: 58 tests, 0 failures, 0 errors, 0 compile errors
  ✓ release_readiness: GO (8 checks)
```

Full output: [`docs/runs/B-brownfield/console.txt`](docs/runs/B-brownfield/console.txt).

## What is real and what is replayed

| Evidence | Agent answers | Human decisions | Builds, tests, gates, audit | Outcome |
|---|---|---|---|---|
| [A, B, B-fault, C](docs/runs/README.md) (replayed) | Written offline, labelled `provenance: authored-offline` everywhere | Scripted (`human-decisions.yaml`), labelled `scripted` | Real | A, B, C released; B-fault safe-stopped as intended |
| [A, B live](docs/runs/live/README.md) | `claude-opus-5-5`, labelled `recorded-live` with prompt hashes | Made at the console by a person | Real | All four runs (A and B, twice each) safe-stopped before release |

The replayed runs show the whole lifecycle end to end, deterministically and offline. The live
runs show the engine meeting a real model: the model asked clarification questions the
authored answers did not, made mistakes that retries and route-backs fixed (a stale approval
re-approved by a person, test code that did not compile sent back to testing), and exposed
five engine defects: answers truncated by the output budget, an empty "no change needed"
answer rejected, an API error inside a stream misread, prompt hashes that differed between
Windows and Linux, and a route-back that reverted a task while a task built on it kept its
code. All five are fixed with tests; each run was made before the fixes that followed it and
is kept as recorded. Scenario C was not run live.
Record them again with `scripts\record-live.ps1 -Name "you"` (the key is read only from
`ANTHROPIC_API_KEY`).

## Documentation

| Document | Contents |
|---|---|
| [Final summary](docs/SUMMARY.md) | What was built, what is verified, what remains |
| [Architecture](docs/ARCHITECTURE.md) | Both systems, agents and their boundaries, key decisions |
| [Workflow and graph](docs/WORKFLOW.md) | Graph, gates, lifecycle, failure routing, approvals, re-planning, execution record |
| [Scenarios](docs/SCENARIOS.md) | A, B, C walkthroughs with links to evidence |
| [Run evidence](docs/runs/README.md) and [live runs](docs/runs/live/README.md) | Reports, audit logs, metrics and patches of every committed run |
| [Setup](docs/SETUP.md) | Build, run, CLI reference, live recording (Windows and bash) |
| [Testing strategy](docs/TESTING.md) | Test layers, coverage, what is not tested |
| [Risks and trade-offs](docs/RISKS.md) | Choices, risks, security review |
| [Assumptions and limitations](docs/ASSUMPTIONS.md) | Including requirement traceability |
