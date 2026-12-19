# Architecture

The repository holds two independent Maven modules that meet only through the file system:

```
url-shortener/   Spring Boot 4.2 service (Java 21). The product, and the codebase the agents change.
orchestrator/    Plain Java 21 engine that runs the agentic SDLC graph against a copy of a codebase.
scenarios/       Inputs for the three demonstrations (requirement, scripted human decisions, recordings).
docs/runs/       Committed execution evidence from running those scenarios.
```

The orchestrator never edits `url-shortener/` in place. Every run copies it into an isolated
git workspace (`runs/<id>/workspace`), and the result of a successful run is a tagged commit
plus `release.patch`. A human decides whether to apply that patch.

## 1. URL shortener

```
HTTP ──► RateLimitFilter (POST create paths, token bucket per client IP, 429 + Retry-After)
     ──► LinkController / StatsController / RedirectController
           │                    │                    │
           ▼                    ▼                    ▼
       LinkService        AnalyticsService      LinkService.resolveForRedirect
   (UrlValidator,           (JPQL aggregates)        │
    AliasPolicy,                                     ▼
    CodeGenerator)                             LinkResolver (@Cacheable "links", Caffeine)
           │                                         │
           ▼                                         ▼
     LinkRepository ◄──────── H2 (PostgreSQL mode), Flyway migrations V1, V2
                                     ▲
     ClickRecorder (bounded queue, scheduled batch writes) ◄── RedirectController (GET only)
```

| Concern | How it is handled |
|---|---|
| Short codes | 7-character base62 from `SecureRandom`; collisions retried (bounded), and the unique constraint is the real guard against races. |
| Custom aliases | `^[A-Za-z0-9_-]{3,32}$`, reserved words (`api`, `admin`, `actuator`, ...) refused, conflicts answered 409 `alias_conflict` (checked up front and again by the unique constraint). |
| URL validation | http/https only, length cap, no embedded credentials, no private, loopback, link-local, CGNAT, ULA or metadata hosts, including decimal and hex IP tricks. Prevents the service being used as an open redirect into internal networks. |
| Expired and invalid links | Unknown code 404 `not_found`; expired or deactivated 410 `gone`. Responses carry `status` ACTIVE / EXPIRED / DEACTIVATED. |
| Redirect latency | Reads go through a Caffeine cache of a small projection (`ResolvedLink`). Writes that change resolution evict the code. Redirects answer 302 with `Cache-Control: no-store` so browsers do not pin a destination. |
| Analytics | Clicks are classified (bot, device, browser, referrer host) on the request thread and queued; a scheduled task batch-inserts them. A full queue drops and counts the click instead of slowing redirects. Visitors are a salted SHA-256 of IP and user agent, truncated: no raw IPs are stored. Stats: totals, unique visitors, per-day series, top referrers, devices, browsers, bot clicks. |
| Admin operations | Deactivation and stats need `X-Admin-Key`, compared in constant time. |
| Errors | Every error is an RFC 7807 problem document with a stable `code`. When the service cannot complete a request (for example no free code after the retry limit) it answers 503 `unavailable` and logs the stack trace; clients never see internals. |
| Configuration | Typed `@ConfigurationProperties` records with environment overrides. Time comes from an injected `Clock`, so expiry and analytics are tested deterministically. |
| Operability | Actuator health, info and metrics; counters for recorded, dropped and bot clicks and rate-limit rejections; a queue depth gauge. |

## 2. Orchestrator

```
            ┌───────────── Main (CLI: run, resume, status, approve, reject, answer, verify, metrics, validate-graph)
            ▼
      Orchestrator  (single coordinator thread; agents run on virtual threads)
   ┌───────┼──────────────┬──────────────┬──────────────┬──────────────┐
   ▼       ▼              ▼              ▼              ▼              ▼
 Graph   Gates        Agents         PolicyEngine   FailureRouter   Workspace (git)
 spec +  (entry/exit  (8 roles +     (secrets,      (retry, route-   (apply edits atomically,
 validator checks)    2 tools)        permissions,   back, fallback,  checkpoint commit per node,
                                      migrations)    escalate, stop)  revert, tag, reset)
   │                     │
   ▼                     ▼
 ArtifactStore        LlmClient: live (Anthropic API) │ record │ replay (cassettes)
 (versioned,          BuildRunner: Maven (compile / test, parses surefire XML)
  content-hashed)
   │
   ▼
 state.json (execution record) · audit.jsonl (hash-chained events) · metrics.json · report.md
```

### Main ideas

- **The graph is data.** `orchestrator/src/main/resources/graphs/sdlc-graph.yaml` declares
  nodes, dependencies, inputs and outputs, entry and exit gates, write permissions, approval
  policy, impact, retry limits, timeouts, fallbacks and run budgets. It is validated before
  every run (cycles, unknown agents or gates, inputs nobody produces, HIGH impact without
  approval, limits out of range). See [WORKFLOW.md](WORKFLOW.md).
- **Runtime expansion.** After design succeeds, the `code_generation` template becomes one node
  per planned task (`code_generation:T1`, `:T2`, ...) with the plan's dependencies between them.
  The expanded graph is validated again before anything runs.
- **Agents are bounded.** Each agent gets a typed context, may read only its declared inputs,
  and returns artifacts and file edits. It cannot write files itself: the engine applies edits
  only after policy and gates pass, only inside the node's `writes` globs, and only after any
  required human approval.
- **Facts over claims.** Code review and release readiness are deterministic and re-derive
  facts from recorded data (the test report's real surefire results, the final diff, the audit
  chain) instead of trusting other agents. This is a deliberate choice, not a shortcut: these
  two agents decide whether work may ship, so their verdict must be reproducible from the
  evidence and must not be something a model can be talked into (by prompt injection in a
  requirement or a code comment, for example). The cost is that they judge only what their
  rules check; a model-based reviewer fits as an advisory input to the human release
  checkpoint, not as the gate (see [RISKS.md](RISKS.md)).
- **Everything is recorded.** Artifacts are versioned and content-hashed; every state change
  is an audit event chained by SHA-256; metrics are computed from the audit log alone.

### Agents

| Agent | Responsibility | Input | Output | Boundary |
|---|---|---|---|---|
| Requirement Analysis (LLM) | Interpret intent, surface ambiguity, produce testable acceptance criteria | `requirement_source` (text, clarifications, amendments) | `requirements` | Writes no files. Blocking open questions stop the graph until a human answers. |
| Codebase scan (tool) | Index modules, endpoints, entities, migrations, tests, call sites | target workspace | `codebase_index` | Read only. |
| Planning (LLM) | Decompose into tasks with dependencies and owned criteria | `requirements`, `codebase_index` | `task_plan` | Cannot change stages or gates; the plan must form a valid graph (`task_graph_valid`). |
| Architecture / Design (LLM) | Design per task, impact on modules, APIs, data flows; classify risk | `requirements`, `task_plan`, `codebase_index`, current source | `design` | Writes no code. Its impact list is merged with callers computed from the code. HIGH risk needs approval. Files marked create/modify are checked against the baseline. |
| Code Generation (LLM, one node per task) | Implement one task | only its task slice (plan entry, design entry, owned criteria text, constraints) | file edits, `code_changes:<task>` | `src/main/**` only. Must pass policy and compile. Schema or build changes need approval. |
| Testing (LLM) | Tests for every acceptance criterion, written in parallel with the code from the contract | `requirements`, `design`, `codebase_index` | test edits, `test_plan` (criterion to test ids) | `src/test/**` only; may not modify, disable, weaken or delete existing tests. |
| Build and test (tool) | Compile and run the whole suite | all code changes, `test_plan` | `test_report` (per-test results from surefire XML) | Holds the workspace lock while it runs. |
| Code Review / Quality (deterministic) | Policy on the final diff, every criterion mapped to a passing test, tests changed when code changed, TODO/FIXME | `test_report`, `test_plan`, `requirements`, diff | `review` | Blocking findings route back to the owning code task. |
| Documentation (LLM, template fallback) | Update README and docs | `requirements`, `design`, code changes | doc edits, `docs_changes` | `docs/**` and `README.md` only. Falls back to a deterministic template marked `degraded`. |
| Release Readiness (deterministic) | GO / NO_GO from recorded facts | `review`, `docs_changes`, `test_report`, run state, audit log | `release_report` | Always needs a human RELEASE approval. Tags the release and writes `release.patch`. |

### LLM modes

| Mode | What happens |
|---|---|
| `replay` (default) | Answers come from `scenarios/<s>/cassettes/<node>/<call>.json`. Fault overlays (`faults/<name>/cassettes`) are searched first. Deterministic and offline. |
| `live` | Calls the Anthropic Messages API (`claude-opus-5-5`, fallback `claude-opus-4-8` on a refusal), using the credentials the Anthropic Java SDK reads from the environment (`ANTHROPIC_API_KEY`). |
| `record` | Live, and writes each exchange as a cassette with `provenance: recorded-live` and the prompt hash, under `scenarios/<s>/live/cassettes`. Replay them with `--recording live`. |

Every LLM call is audited with its mode, source, provenance, prompt hash, `promptCheck`
(`matched`, `unverified` for hand-authored answers that carry no hash, or `live`), tokens and
latency. A recorded answer whose prompt hash differs from the prompt the engine builds now is
refused (RECORDING_STALE, safe stop) instead of replayed. Authentication and configuration
errors from the API are terminal (LLM_CONFIG); only transient errors are retried. The cassettes committed here are
`provenance: authored-offline`: they were written by hand for the offline demo, not produced by
a model. See [ASSUMPTIONS.md](ASSUMPTIONS.md).

## 3. Key design decisions

| Decision | Why | Alternative rejected |
|---|---|---|
| Two separate modules, isolated git workspace per run | The engine can be pointed at any Maven codebase; a failed run can never damage the source tree; each node's change is a commit that can be reverted precisely. | Editing the module in place; in-memory patches. |
| Graph in YAML, validated, expanded at runtime | Reviewable and diffable governance; decomposition from the planner becomes real graph nodes with real dependencies. | Hard-coded pipeline; a fixed set of code nodes. |
| Selective re-planning by input hashes | A node is invalidated only when the hash of one of its own inputs changes. Code tasks see only their slice, so an unrelated requirement change keeps their work. | Re-running everything downstream of a change. |
| Approvals bound to proposal hashes | An approval covers exact content. If the content changes it goes STALE and a new approval is needed; identical content reuses it. | Approving a node by name. |
| Deterministic review and release gates | The facts that decide a release should not be generated by a model. | LLM reviewer as the gate. |
| Real Maven builds even in replay mode | "Done" means tests actually pass. The recordings replace only the model, never the evidence. | Simulated build results. |
| Single coordinator thread, virtual threads for agents | Only the coordinator writes the execution record, so state transitions, audit events and approvals happen in one order. Agents run in parallel and receive a reference to the run state for reading. The agents that read it heavily (code review, release readiness) run after their upstream nodes have finished, but the reference is not an immutable snapshot, so this rests on graph ordering rather than on the type system. Handing agents a frozen copy would close that gap. | Shared mutable state across worker threads. |
| `Orchestrator.java` as one class (about 1,150 lines) | The scheduling loop, gate evaluation, approval handling, failure routing and rollback all mutate the same run state under the same lock, and keeping them together makes the ordering easy to audit. The collaborators that have no such coupling (graph validation, gates, policy, failure router, workspace, artifact store, audit, metrics) are already separate classes with their own tests. | Splitting by stage, which would spread one state machine across several classes. The next split, if the class grows, is approval handling and rollback/safe stop into their own components. |
| H2 in PostgreSQL mode | Runs anywhere with no setup; migrations are written to stay portable to PostgreSQL. | Requiring Docker or a database for the demo. |
