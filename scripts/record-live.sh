#!/usr/bin/env bash
# Records scenarios A, B and C against the Anthropic API (see record-live.ps1 for the details;
# this is the same flow for macOS and Linux). The key is read from ANTHROPIC_API_KEY only.
# Usage: scripts/record-live.sh "your name" [A B C]
set -euo pipefail
cd "$(dirname "$0")/.."
NAME=${1:?usage: scripts/record-live.sh "your name" [A B C]}; shift || true
ONLY=$(echo "${*:-A B C}" | tr "," " ")
[ -n "${ANTHROPIC_API_KEY:-}" ] || { echo "ANTHROPIC_API_KEY is not set" >&2; exit 1; }

mvn -B -q -f url-shortener/pom.xml test
mvn -B -q -f orchestrator/pom.xml package
JAR=orchestrator/target/orchestrator.jar

for key in $ONLY; do
  case $key in
    A) dir=A-greenfield; decisions=scripted ;;
    B) dir=B-brownfield; decisions=scripted ;;
    C) dir=C-ambiguous;  decisions=manual ;;
    *) echo "unknown scenario $key" >&2; exit 1 ;;
  esac
  id=$dir-live; n=2   # keep earlier evidence: a second recording gets -live-2, -live-3, ...
  while [ -e "docs/runs/live/$id" ]; do id=$dir-live-$n; n=$((n+1)); done
  rm -rf "runs-live/$id"
  set +e
  java -jar "$JAR" run --scenario "scenarios/$dir" --mode record --runs runs-live --run-id "$id" \
       --decisions "$decisions" --interactive --by "$NAME"
  echo "== $id exit code $?"
  set -e
  [ -d "runs-live/$id" ] && java -jar "$JAR" export "runs-live/$id" "docs/runs/live/$id"
done
echo "Commit with: git add scenarios docs/runs/live && git commit -m 'Live recordings' && git push"
