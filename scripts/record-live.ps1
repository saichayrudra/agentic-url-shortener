<#
Records scenarios A, B and C against the Anthropic API and saves the evidence for committing.

  - Reads the key from the ANTHROPIC_API_KEY environment variable only. Never put the key in a file.
  - A and B use the scripted decisions in each scenario; if the model leads somewhere they do not
    cover, you are asked at the console.
  - C runs with manual decisions: you answer the clarification questions and give the approvals
    yourself. That run is the evidence that a person, not a script, made the decisions.
  - Each run's recordings go to scenarios/<s>/live/cassettes; its evidence to docs/runs/live/<run>.

Usage (from the repository root, in a NEW PowerShell window after `setx ANTHROPIC_API_KEY ...`):
  powershell -ExecutionPolicy Bypass -File scripts\record-live.ps1 -Name "your name"
#>
param(
    [Parameter(Mandatory = $true)][string]$Name,
    [string[]]$Only = @("A", "B", "C"),
    # Print the scenarios that would be recorded and exit (used by CI to test argument parsing)
    [switch]$CheckOnly
)
$ErrorActionPreference = "Stop"
# Show the run's UTF-8 symbols correctly in Windows PowerShell
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false   # no BOM in redirected output
Set-Location (Join-Path $PSScriptRoot "..")

# -Only accepts "A,C", "A C" or A,C: with -File, PowerShell passes "A,C" as one string, so split it here.
$Only = @($Only | ForEach-Object { $_ -split '[,\s]+' } | Where-Object { $_ } | ForEach-Object { $_.Trim().ToUpper() })
foreach ($k in $Only) {
    if ($k -notin @("A", "B", "C")) { throw "unknown scenario '$k' in -Only (use A, B and/or C, for example -Only A,C)" }
}
if ($CheckOnly) { Write-Host "scenarios: $($Only -join ' ')"; exit 0 }

if (-not $env:ANTHROPIC_API_KEY) {
    throw "ANTHROPIC_API_KEY is not set in this window. After 'setx', open a new PowerShell window and try again."
}
foreach ($tool in @("java", "mvn", "git")) {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) { throw "$tool is not on PATH" }
}

Write-Host "== building (shortener tests, orchestrator tests and jar)"
mvn -B -q -f url-shortener/pom.xml test
if ($LASTEXITCODE -ne 0) { throw "url-shortener tests failed" }
mvn -B -q -f orchestrator/pom.xml package
if ($LASTEXITCODE -ne 0) { throw "orchestrator build failed" }

$jar = "orchestrator/target/orchestrator.jar"
$runs = "runs-live"
$scenarios = @{
    "A" = @{ Dir = "A-greenfield"; Decisions = "scripted" }
    "B" = @{ Dir = "B-brownfield"; Decisions = "scripted" }
    "C" = @{ Dir = "C-ambiguous";  Decisions = "manual" }
}
$results = @()
foreach ($key in $Only) {
    $s = $scenarios[$key]
    # Keep earlier evidence: a second recording of the same scenario gets -live-2, -live-3, ...
    $id = "$($s.Dir)-live"
    $n = 2
    while (Test-Path "docs/runs/live/$id") { $id = "$($s.Dir)-live-$n"; $n++ }
    $runDir = Join-Path $runs $id
    if (Test-Path $runDir) { Remove-Item -Recurse -Force $runDir }
    Write-Host ""
    Write-Host "== recording $id (decisions: $($s.Decisions))"
    java -jar $jar run --scenario "scenarios/$($s.Dir)" --mode record --runs $runs --run-id $id `
        --decisions $s.Decisions --interactive --by $Name
    $code = $LASTEXITCODE
    $outcome = switch ($code) { 0 { "COMPLETED" } 2 { "SAFE_STOPPED" } 3 { "PAUSED" } default { "ERROR ($code)" } }
    if (Test-Path $runDir) {
        java -jar $jar export $runDir "docs/runs/live/$id"
    }
    $results += "{0,-22} {1}" -f $id, $outcome
}

Write-Host ""
Write-Host "== results"
$results | ForEach-Object { Write-Host "  $_" }
Write-Host ""
Write-Host "A safe stop is a valid result (the engine refused to release); it is still evidence."
Write-Host "To hand the recordings back, commit and push them to the PR branch:"
Write-Host "  git add scenarios docs/runs/live"
Write-Host "  git commit -m `"Live recordings of scenarios A, B and C`""
Write-Host "  git push"
