## Standing Constraints

## Driver Constraints (from the driver brief; binding on every sub-agent)

- Never open/cat/grep/source/print any .env file, scripts/concertino/.concertino.env included; no env-dumping commands; never read /proc/*/environ.
- Quoted heredocs only (`<<'EOF'`); file edits via separate Write/Edit calls; no python/perl/sed in-place edits; no pipes/redirects on test runs (save evidence with Write).
- No pkill/pgrep/killall; exact PIDs only. Stop anything you start by exact PID before handing back; no open-ended wait loops.
- sbt runs start with exactly `nice -n 19 sbt -J-Xmx3g`; Bash timeout 600000.
- Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-2123/ (TMPDIR for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2123).
- No production code change in the final diff; the spec must never resolve a public address; never run a mutation that could reach a connect to a non-loopback address.
- No prod, no release, no concertino sync. A permission refusal parks: never retry it in another shape.

## 1. Red first (original spec)

- [x] 1.1 Run the ORIGINAL spec green (`nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.SqlConnectorConfigShapeSpec"` from backend/), then apply design D3 mutations M1-M5 one at a time to production code, run the full spec file each time, revert each; write the outputs to `openspec/changes/tidy-sql-shape-spec-clues/red-before.txt` showing M1/M5 as a bare MatchError (value printed, NO host) and M4 reporting only the execute failure (quote that single failure line)
- [x] 1.2 Commit `red-before.txt` (and the planning artifacts) BEFORE editing the spec; verify `git diff --stat HEAD~1` shows no production file

## 2. Spec change

- [x] 2.1 Replace `val Left(msg) = result` in the URL-syntax host loop with an explicit match that `fail`s inside the `withClue` (D1); verify by M1 naming the host
- [x] 2.2 Split "surface the dialect refusal verbatim from execute and testConnection" into two tests, each with its own resolver, explicit match and message assertion (D2); verify by M2/M3/M4
- [x] 2.3 Run the new spec green, plus neighbours `SqlConnectorEgressGuardSpec` and any other `com.helio.domain.connectors.SqlConnector*Spec`; record in `after.txt`

## 3. Mutation proof (new spec)

- [x] 3.1 Re-apply M1-M5 on the NEW spec one at a time (full spec file each), revert each; append to `after.txt`; write `mutations.md` (mutation, original result, new result, failing test + message)
- [x] 3.2 Confirm `git diff --stat` against the base touches only the spec and this change dir, and `grep -n "93.184\|getByName" SqlConnectorConfigShapeSpec.scala` returns nothing
