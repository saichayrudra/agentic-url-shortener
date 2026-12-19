#!/usr/bin/env bash
# Builds everything and runs the three demonstration scenarios (plus the brownfield safe-stop
# fault) in replay mode with scripted human decisions. Each run does real Maven builds and test
# runs of the url-shortener in an isolated git workspace. Output goes to ./runs/<run-id>/.
set -euo pipefail
cd "$(dirname "$0")/.."

mvn -B -q -f url-shortener/pom.xml test            # also warms the Maven cache for the runs
mvn -B -q -f orchestrator/pom.xml package           # unit tests + orchestrator.jar

JAR=orchestrator/target/orchestrator.jar
RUNS=${RUNS:-runs}
rm -rf "$RUNS"

run() { # scenario run-id [extra args]
  local scenario=$1 id=$2; shift 2
  set +e
  java -jar "$JAR" run --scenario "scenarios/$scenario" --source url-shortener --runs "$RUNS" --run-id "$id" "$@"
  local code=$?
  set -e
  echo "== $id exit code $code"
  java -jar "$JAR" verify "$RUNS/$id"
  return 0
}

run A-greenfield A-greenfield
run B-brownfield B-brownfield
run B-brownfield B-brownfield-persistent-defect --fault persistent-defect
run C-ambiguous  C-ambiguous

echo
echo "Reports: $RUNS/*/report.md   (exit codes: 0 completed, 2 safe-stopped, 3 paused)"
