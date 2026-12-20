# Final engineering summary

## What was built

1. **URL shortener service** (`url-shortener/`, Spring Boot 4.2, Java 21): create links with
   generated codes or custom aliases, redirect, details, deactivation, expiry, click analytics
   and usage statistics. Security and reliability controls: strict URL validation (open-redirect and
   internal-network protection), alias policy with reserved words, conflict handling backed by a unique
   constraint, constant-time admin key, per-client rate limiting with `Retry-After`, a
   redirect cache with explicit eviction, non-blocking batched click recording with bounded
   memory, salted visitor hashes instead of IPs, Flyway migrations, problem+json errors,
   actuator health and metrics.
2. **Agentic SDLC orchestrator** (`orchestrator/`, Java 21): a stateful engine that executes a
   validated YAML dependency graph of eight agents with parallel waves and joins, entry and
   exit gates, runtime expansion of the plan into per-task nodes, policy guardrails and write
   permissions, human approvals bound to content hashes (stale on change), bounded retries,
   route-back to the owning task, fallback, per-node git checkpoints with precise rollback,
   safe stop to the baseline, selective re-planning by input hashes, a hash-chained audit log,
   metrics computed from that log, and a CLI for running, pausing, deciding and resuming.
3. **Three scenarios** plus a fault overlay, run end to end with real Maven builds, with the
   evidence committed under `docs/runs/`; and live-model runs of A and B, twice each
   (`docs/runs/live/`), recorded on Windows with a person deciding at the console.
4. **Documentation**: architecture, workflow and graph, scenarios, setup, testing strategy,
   risks and trade-offs, assumptions and limitations, and this summary. CI runs everything.

## What is verified

| Claim | Evidence |
|---|---|
| The service meets its contract | 55 tests pass (`mvn test` in `url-shortener/`) |
| The engine's mechanisms work, including failure paths | 62 unit and engine tests pass (`mvn package` in `orchestrator/`) |
| The whole system works end to end | 5 scenario runs pass as assertions (`mvn test -Pscenarios`) |
| A: requirement to released feature | [run](runs/A-greenfield/report.md): 2 dependent tasks, 59 tests green, GO |
| B: brownfield change with governance and recovery | [run](runs/B-brownfield/report.md): design rejected then revised, migration approved, real regression caught, route-back with rollback, 58 tests green, MTTR 12.7 s |
| B fault: non-convergence stops safely | [run](runs/B-brownfield-persistent-defect/report.md): safe stop, workspace reset to baseline, nothing released |
| C: ambiguity handled within approved bounds; selective re-plan | [run](runs/C-ambiguous/report.md): 3 blocking questions answered, amendment re-planned 4 nodes, T1 and T2 kept, T3 added, approval went stale and was re-approved, 61 tests green |
| Execution records are tamper-evident | `verify` reports every committed audit chain intact, live runs included |
| The engine copes with a real model and real API failures | [live runs](runs/live/README.md): model-raised clarifications answered by a person, failed answers retried, a billing error stopped the run at once without retries, every run ended in a safe stop with nothing released |
| It works on Windows as well as Linux | CI runs all tests and the 5 end-to-end scenarios on Ubuntu and Windows |

## What is not verified, and what remains

| Item | Status | Suggested next step |
|---|---|---|
| Live model runs | A and B were each run live twice with `claude-opus-5-5` on Windows, with the person answering and approving at the console ([evidence](runs/live/README.md)). None reached a release: each stopped safely. The live runs found five engine defects (output budget, empty-edit validation, stream error classification, cross-platform prompt hashes, route-back leaving a dependent task's code in place), all fixed with tests. C was not run live. | Re-record A, B and C with the fixes and some API credit: `scripts/record-live.ps1 -Name ... ` ; compare the paths taken with the authored runs. |
| LLM client code | Exercised by hand in the live runs; error classification and prompt hashing are unit-tested; no automated test against the API | Smoke test in CI behind a secret. |
| Flaky-test handling in the router | Missing (one flaky test was found and fixed by hand) | Re-run failures once before routing. |
| Semantic code review | Review is rule-based | Advisory LLM reviewer feeding a human checkpoint. |
| Production hardening of the service | H2, per-instance rate limits and click queue; startup already fails on placeholder secrets outside the `local` profile | PostgreSQL with Testcontainers, shared rate-limit store, durable click stream, per-user auth. |
| Sandboxed test execution | Generated tests run on the host with a scrubbed environment and policy rules | Run builds in a container with no network and no credentials. |
| Orchestrator as a service | CLI with file-based state | Database-backed state, API and dashboard over the same engine. |

## Engineering judgement, briefly

- The release decision is made from facts the system recorded (surefire results, the final
  diff, the audit chain, approval status), never from an agent's say-so.
- Governance is data: the graph, gates, write permissions and approval policies are reviewable
  YAML, validated before every run, so changing controls is a reviewed change, not a code edit.
- Re-planning is precise because each code task depends only on its own slice of the plan;
  scenario C shows unchanged tasks surviving a requirement change on real code.
- Failure handling distinguishes "try again", "fix upstream", "ask a human" and "stop": every
  path is bounded, and the safe stop always leaves the target untouched.
- Scenario results stay as `release.patch` files rather than being merged into
  `url-shortener/`, on purpose: every scenario starts from the same baseline, so the runs stay
  independent, repeatable and comparable.
- The demo is honest about what is simulated (the model's answers) and what is not (everything
  else), and the same runs can be repeated with a live model.
