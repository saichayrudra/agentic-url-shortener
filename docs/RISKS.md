# Risks and trade-offs

## Trade-offs made

| Choice | Benefit | Cost |
|---|---|---|
| Replay mode as the default, with authored recordings | Deterministic, offline, free and reviewable demos; CI can run the whole system | The demo shows how the engine handles agent output, not how good a live model's output is. Mitigated by honest provenance labels and a working live/record path. |
| Real Maven builds inside every run | "Tests pass" is a fact, not an agent's claim | Runs take 15 to 30 seconds each; needs JDK and Maven. |
| Deterministic review and release agents | Release decisions rest on recorded facts (surefire results, diff, audit chain) | They catch only what their rules check: no semantic review of design quality. An LLM reviewer could be added as advisory, not as a gate. |
| Code tasks see only their task slice | Precise invalidation on re-plan; smaller prompts | A task cannot notice a cross-cutting concern outside its slice; the design stage must capture it. |
| One coordinator thread | Only one thread writes the execution record; easy to reason about | Throughput is bounded by one engine per run (fine for SDLC workflows that are minutes long). Agents read the run state concurrently through a shared reference; correctness relies on graph ordering, not on an immutable snapshot. |
| Edit operations by exact find/replace | Edits fail loudly (PATCH_CONFLICT) instead of applying to the wrong place | Models must quote existing code exactly; whole-file replace is allowed as an alternative. |
| Workspace lock around apply and build | A build never sees half-applied edits | Parallel code tasks serialize at apply time (not during generation). |
| H2 in PostgreSQL mode | Zero-setup demo | Not proof of PostgreSQL behaviour; production would run the same Flyway migrations on PostgreSQL and test with Testcontainers. |
| In-memory click queue | Redirects never wait on a database write | Up to one flush interval of clicks can be lost on a crash; dropped clicks are counted. A durable queue (Kafka, Redis streams) is the production answer. |
| In-process rate limiter per client IP | Simple and dependency-free | Per instance only, and behind a proxy all clients share one IP. Production: a shared store and a trusted-proxy list for `X-Forwarded-For`. |
| HTTP 200 with per-item status for bulk create (scenario A) | Simple for clients and spreadsheet tools | Clients must read item statuses; 207 Multi-Status would be more explicit. |

## Risks and mitigations

| Risk | Likelihood / impact | Mitigation in place | Remaining gap |
|---|---|---|---|
| An agent writes outside its remit (secrets, CI files, other modules) | Medium / High | Per-node `writes` globs, protected paths, secret and banned-API patterns, path-escape checks; edits applied only by the engine | Pattern-based secret detection can miss novel formats. |
| An agent weakens tests to get green | Medium / High | Tests may not be deleted, disabled or have methods removed; existing-test edits are flagged; review requires every criterion to map to a passing test | A new but weak test still passes the rules; human review of the test plan remains important. |
| Rework loops burn time and tokens | Medium / Medium | Bounded attempts per node, route-back budget, total attempt and LLM-call budgets, convergence detection | Budgets are per run, not per organisation. |
| A human approves something different from what is applied | Low / High | Approvals bind to content hashes; changed content makes them STALE; release approval binds to the workspace head | None known. |
| Tampering with the execution record | Low / High | Hash-chained audit log, verified before release and by `verify` | The chain is not anchored externally (no signed checkpoint), so a full rewrite of the file is detectable only against a copy. |
| Flaky tests trigger wrong route-backs | Medium / Medium | Found and fixed one (click flush race); failures carry test ids so owners are precise | No automatic flaky-test detection (re-run once before routing). |
| Unrelated test failures routed to the wrong task | Low / Medium | Owners come from criteria and file hints; unknown owners route to all code tasks | Can cost an extra attempt before convergence stops the run. |
| Prompt injection through requirements or code comments | Medium / Medium | Agents cannot act directly; every effect goes through policy, gates and approvals | Content is not screened before it reaches the model. |
| Live model output differs from the recordings | High / Low | Engine handles any path: retries with feedback, route-back, clarification, safe stop | Not yet demonstrated with a live model; `scripts/record-live.ps1` / `.sh` records A, B and C in one command. |
| Generated tests run with the developer's privileges | Medium / High | Builds get a scrubbed environment (an allowlist; API keys and tokens are removed); generated tests may not start processes, read environment variables, open network connections, read home-directory credentials or call `System.exit` (policy, enforced on `src/test` too); builds have a hard timeout that kills the process tree | Pattern rules can be evaded by reflection or obfuscation. The production answer is to run builds in a container or VM with no network and no credentials. |
| A hung build blocks the run | Low / Medium | The build runner kills the process tree at its timeout; if a node still does not release the workspace, the coordinator safe-stops the run instead of waiting | A JVM thread that ignores interrupts can outlive the run inside the same process until exit. |
| Replayed answers no longer match current prompts | Medium / Medium | Recorded-live answers carry a prompt hash; a mismatch stops the run (RECORDING_STALE) | Hand-authored answers have no hash and are labelled `unverified`. |

## Security review of the shortener

- Open-redirect and internal-network protection: only http/https, no credentials, no private,
  loopback, link-local, CGNAT, ULA or metadata hosts, including numeric IP encodings. This
  stops the service from being used to send users to internal addresses. It is not SSRF
  protection in the strict sense, because the service never fetches the destination itself;
  for the same reason DNS rebinding (a public name that later resolves to a private address)
  is not covered.
- Enumeration: 7-character base62 codes from `SecureRandom` (about 3.5 x 10^12 values); no
  listing endpoint.
- Admin operations need an API key compared in constant time. The default key in
  `application.yml` is for local use only. Outside the `local` and `test` profiles the service
  refuses to start while the admin key (`SHORTENER_ADMIN_KEY`, 16+ characters) or the visitor
  salt (`SHORTENER_VISITOR_SALT`) is a placeholder.
- Privacy: no raw IPs stored; visitor ids are salted, truncated hashes.
- Abuse: thin by design for a prototype. Only link creation is rate-limited (per client IP,
  in memory); redirects and stats are not. Lookups of unknown codes are not cached, so a flood
  of random codes reaches the database. The limiter keeps one bucket per IP with no eviction,
  so its map grows with the number of distinct clients. Production: a shared limiter with
  bounded, expiring state, a short negative cache for unknown codes, and limits at the edge.
  The domain denylist from scenario C stays in its release patch, not merged into the module.
- Errors never expose stack traces or internals.
