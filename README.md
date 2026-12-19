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
  execution evidence in [`docs/runs/`](docs/runs/README.md).

## Quick start

```bash
scripts/run-scenarios.sh            # tests, build, run all scenarios, verify audit chains (~2 min)
```

or step by step:

```bash
(cd url-shortener && mvn test && mvn spring-boot:run -Dspring-boot.run.profiles=local)   # the service on :8080
(cd orchestrator && mvn package)                               # engine + 66 tests
java -jar orchestrator/target/orchestrator.jar run --scenario scenarios/B-brownfield
java -jar orchestrator/target/orchestrator.jar run --scenario scenarios/C-ambiguous --decisions manual
```

Needs JDK 21, Maven 3.9 and git. No database, Docker or API key. Details: [SETUP](docs/SETUP.md).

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

## Important honesty note

No API key was available, so the agents' answers in `scenarios/` were written offline and are
labelled `provenance: authored-offline` in every recording and every audit event. Everything
else is real: gates, policies, approvals, git checkpoints and rollbacks, re-planning, and every
compile and test run (real Maven builds of the service). `--mode live` and `--mode record` call
the Anthropic API instead. Scenarios A and B were also run live against `claude-opus-5-5`
([docs/runs/live](docs/runs/live/README.md)). None of the live runs reached a release: each
stopped safely, and what stopped them (truncated answers, an empty-edit validator bug, a
cross-platform prompt-hash bug, and finally an exhausted API credit) is written up there with
the fixes. Scenario C's evidence is the authored replay.

## Documentation

| Document | Contents |
|---|---|
| [Final summary](docs/SUMMARY.md) | What was built, what is verified, what remains |
| [Architecture](docs/ARCHITECTURE.md) | Both systems, agents and their boundaries, key decisions |
| [Workflow and graph](docs/WORKFLOW.md) | Graph, gates, lifecycle, failure routing, approvals, re-planning, execution record |
| [Scenarios](docs/SCENARIOS.md) | A, B, C walkthroughs with links to evidence |
| [Setup](docs/SETUP.md) | Build, run, CLI reference, live mode |
| [Testing strategy](docs/TESTING.md) | Test layers, coverage, what is not tested |
| [Risks and trade-offs](docs/RISKS.md) | Choices, risks, security review |
| [Assumptions and limitations](docs/ASSUMPTIONS.md) | Including requirement traceability |
