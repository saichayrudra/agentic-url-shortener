# Setup and execution

## Requirements

- JDK 21
- Maven 3.9+
- git (the orchestrator uses it for workspaces, checkpoints and rollback)
- Internet access the first time, so Maven can download dependencies. After that, runs work offline (`--offline`).

No database, Docker or API key is needed for the demo.

## Everything in one command

```bash
scripts/run-scenarios.sh
```

It runs the shortener's tests, builds the orchestrator (with its unit tests), runs scenarios
A, B, C and the brownfield safe-stop fault, and verifies each audit chain. Outputs land in
`runs/<run-id>/` (git-ignored); the committed copies are in [`docs/runs/`](runs/README.md).
Expect about two minutes; most of it is real Maven builds inside the runs.

## URL shortener

```bash
cd url-shortener
mvn test                 # 55 unit and integration tests
mvn spring-boot:run -Dspring-boot.run.profiles=local      # http://localhost:8080
```

```bash
curl -i -X POST localhost:8080/api/v1/links -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/docs","alias":"docs"}'
curl -i localhost:8080/docs                                   # 302 to https://example.com/docs
curl -s localhost:8080/api/v1/links/docs/stats -H 'X-Admin-Key: change-me-admin-key'
```

Without the `local` profile the service refuses to start while the admin key or the visitor
salt is still a placeholder. Set `SHORTENER_ADMIN_KEY` (16+ characters), `SHORTENER_VISITOR_SALT`
and `SHORTENER_BASE_URL` for anything beyond local use. API and
configuration: [`url-shortener/README.md`](../url-shortener/README.md).

## Orchestrator

```bash
cd orchestrator
mvn package                      # 62 unit and engine tests, builds target/orchestrator.jar
mvn test -Pscenarios             # 5 end-to-end scenario runs with real Maven builds (~2 min)
cd ..
```

Run from the repository root:

```bash
JAR=orchestrator/target/orchestrator.jar

java -jar $JAR validate-graph                                    # graph checks and execution waves
java -jar $JAR run --scenario scenarios/A-greenfield             # replay mode, scripted decisions
java -jar $JAR run --scenario scenarios/B-brownfield --fault persistent-defect   # ends in safe stop
java -jar $JAR run --scenario scenarios/C-ambiguous --decisions manual           # pauses for you

java -jar $JAR status  runs/<run-id>
java -jar $JAR answer  runs/<run-id> APR-1 --by you --answer "Q1=..." --answer "Q2=..." --answer "Q3=..."
java -jar $JAR approve runs/<run-id> APR-2 --by you
java -jar $JAR reject  runs/<run-id> APR-2 --by you --comment "what to change"
java -jar $JAR resume  runs/<run-id>

java -jar $JAR verify  runs/<run-id>     # audit hash chain
java -jar $JAR metrics runs/<run-id>     # metrics recomputed from the audit log
```

Options for `run`: `--source DIR` (default `url-shortener`), `--runs DIR` (default `runs`),
`--run-id ID`, `--mode replay|live|record`, `--recording authored|live`, `--fault NAME`,
`--decisions scripted|manual`, `--interactive --by NAME` (answer and approve at the console
instead of with separate commands), `--graph FILE`, `--offline` (Maven offline).
`export RUN_DIR DEST_DIR` verifies a run's audit chain and copies its evidence without the
workspace. Exit codes: 0 completed, 2 safe-stopped,
3 paused for a human, 1 error.

### Live and record modes

Live mode sends the agents' prompts to the Anthropic API instead of reading recordings. Record
mode does the same and also saves every answer, with the SHA-256 of its prompt, under
`scenarios/<s>/live/cassettes`. The key is read only from the environment (`ANTHROPIC_API_KEY`);
never put it in a file in this repository. Builds started by the orchestrator get a scrubbed
environment, so neither the key nor other secrets reach generated code or its tests. Without a
key, live and record modes stop before any work starts.

One command records A, B and C live and exports the evidence:

```powershell
# Windows PowerShell (after: setx ANTHROPIC_API_KEY "..." and opening a new window)
powershell -ExecutionPolicy Bypass -File scripts\record-live.ps1 -Name "your name"
```

```bash
# macOS / Linux
export ANTHROPIC_API_KEY=...   # in your shell, not in a file
scripts/record-live.sh "your name"
```

A and B use scripted decisions. C is a manually approved run: the console asks you to answer
the clarification questions and to approve or reject the design and the release, and records
you as the approver. The results go to `docs/runs/live/<run>` and the recordings to
`scenarios/<s>/live`; the script prints the `git add` and `git commit` commands at the end.
To record some scenarios only, pass `-Only A,C` (PowerShell) or `A C` (bash).

Replay a live recording, offline, with `--recording live`:

```bash
java -jar $JAR run --scenario scenarios/A-greenfield --recording live
```

Replay checks each prompt against the hash stored with its answer. If the engine now builds a
different prompt, the node stops with RECORDING_STALE and asks you to re-record, so a replay
can never pass off an answer to an old prompt as current. The authored recordings have no
hash (they were written by hand) and the run says so on its second line.

To record only some scenarios, pass `-Only A` (PowerShell) or `A` as an extra argument
(bash). A repeat recording keeps the earlier run's evidence (it is exported as `-live-2`, ...),
but replaces that scenario's recorded answers.

Model choice: `ORCH_MODEL` (default `claude-opus-5-5`), `ORCH_FALLBACK_MODEL` (default
`claude-opus-4-8`). Responses are streamed with an output budget of at least 64,000 tokens
(`ORCH_MAX_TOKENS`), because adaptive thinking spends from the same budget; a truncated answer
is retried once at the 128,000-token ceiling instead of being resent unchanged. Authentication and configuration errors (401, 403, 400) stop the run at
once; only timeouts, 408/409/429 and 5xx are retried.

Live mode had not been run when this was written (no key was available in the build
environment); see [ASSUMPTIONS.md](ASSUMPTIONS.md). A model's answers will differ from the
authored ones, so a live run may take other paths through the graph, which the engine is built
to handle.

## CI

`.github/workflows/ci.yml` runs the shortener tests, the orchestrator unit tests, and the
end-to-end scenarios on every push and pull request, on Ubuntu and on Windows.
