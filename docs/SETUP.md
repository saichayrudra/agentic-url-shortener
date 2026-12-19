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
mvn test                 # 53 unit and integration tests
mvn spring-boot:run      # http://localhost:8080
```

```bash
curl -i -X POST localhost:8080/api/v1/links -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/docs","alias":"docs"}'
curl -i localhost:8080/docs                                   # 302 to https://example.com/docs
curl -s localhost:8080/api/v1/links/docs/stats -H 'X-Admin-Key: change-me-admin-key'
```

Set `SHORTENER_ADMIN_KEY` and `SHORTENER_BASE_URL` for anything beyond local use. API and
configuration: [`url-shortener/README.md`](../url-shortener/README.md).

## Orchestrator

```bash
cd orchestrator
mvn package                      # 39 unit and engine tests, builds target/orchestrator.jar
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
`--run-id ID`, `--mode replay|live|record`, `--fault NAME`, `--decisions scripted|manual`,
`--graph FILE`, `--offline` (Maven offline). Exit codes: 0 completed, 2 safe-stopped,
3 paused for a human, 1 error.

### Live and record modes

Live mode sends the agents' prompts to the Anthropic API instead of reading recordings:

```bash
export ANTHROPIC_API_KEY=...            # read by the Anthropic Java SDK
export ORCH_MODEL=claude-opus-5-5       # default; ORCH_FALLBACK_MODEL defaults to claude-opus-4-8
java -jar $JAR run --scenario scenarios/A-greenfield --mode live --decisions manual
java -jar $JAR run --scenario scenarios/A-greenfield --mode record   # also writes cassettes (provenance recorded-live)
```

Live mode has not been exercised in this submission (no key was available); see
[ASSUMPTIONS.md](ASSUMPTIONS.md). A model's answers will differ from the authored recordings,
so a live run may take other paths through the graph, which the engine is built to handle.

## CI

`.github/workflows/ci.yml` runs the shortener tests, the orchestrator unit tests, and the
end-to-end scenarios on every push and pull request.
