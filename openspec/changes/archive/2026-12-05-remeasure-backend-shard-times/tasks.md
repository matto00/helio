## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file, not even to compare; never run env-dumping commands (env, printenv, set, export -p, /proc/*/environ); never open scripts/concertino/.concertino.env; never copy .env files or a tree containing one.
- [C2] Quoted heredocs only (<<'EOF'), or Write/Edit; file edits by separate Write/Edit calls, no compound python in-place edits.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop any sbt server you start by exact PID.
- [C4] sbt -J-Xmx3g and nice -n 19; jest 3 workers; Playwright 2 workers total.
- [C5] Bash timeout 600000; one sbt shard per call, well under the timeout; no background run past the tool timeout.
- [C6] Budget exhausted means escalate.
- [C8] No prod, no release, no concertino sync, no MCP deploy; never trigger or re-run workflow runs on main; gh calls read-only except on this PR.
- [C9] No claude.ai session link in PR bodies or commits.
- [C12] Red first: commit the before shard plan and the red locale selftest run (as .txt) before the fix and the regeneration.
- [C13] All scratch and tool output in /home/matt/Development/helio/.concertino/scratch/HEL-1936/ (never /tmp, never the worktree); TMPDIR=/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1936 only for git-hook runs and test-gate-in-isolation.sh.
- [C16] `.github/workflows/ci.yml` must not grow in line count; no change to job/step timeout-minutes, matrix or group settings.

## 1. Measure

- [x] 1.1 Re-run extract-backend-timings.py over every completed main ci.yml run after 46797986177; save as evidence/main-timings.txt
- [x] 1.2 Write evidence/measurement-summary.txt: per-shard n/min/median/p90/max (all distinct executions and attempt-1 only), last-10-runs table, worst pre/post, runs of each max, counting rule, commands
- [x] 1.3 Shard-0 main-only prune and save timings from >= 5 job logs (D2) into the summary
- [x] 1.4 Apply D3: state threshold, verdict, and stop-and-report if worst > 630 s

## 2. Red evidence and before plan

- [x] 2.1 Read the before partition (testGrouping per shard, D5) and list missing/stale weight rows; write evidence/before-shard-plan.txt
- [x] 2.2 Add the comma-locale case to scripts/ci-prune-sbt-cas.selftest.mjs (D6); run it against the unchanged script; save the red output as evidence/red-locale-selftest.txt
- [x] 2.3 Add the selftest-leg parity check's selftest (D7) and record its red run (check absent or mutated) as evidence/red-selftest-leg.txt
- [x] 2.4 Add the generator test for the --setup flag (D5a) and record its red run as evidence/red-gen-setup.txt
- [x] 2.5 Sample >= 5 recent PR runs' backend pre-steps (D4) into the summary; restate job-path sums
- [x] 2.6 Commit 1 (evidence + red tests)

## 3. Fixes

- [x] 3.1 D6: strip every non-digit from $EPOCHREALTIME in ci-prune-sbt-cas.sh; selftest green
- [x] 3.2 D4: --deadline 720 and comment arithmetic updated in place; wc -l ci.yml unchanged or lower; grep live references to the 660 s backend deadline
- [x] 3.3 D7: check script + selftest chained onto check:ci-sbt-guard / :selftest in package.json (no ci.yml growth, no hook change); both green
- [x] 3.4 Commit 2

## 4. Regenerate weights

- [x] 4.1 Download inputs by artifact id, extract fresh JUnit per leg, kept sums == discovered suites (D5)
- [x] 4.2 D5a: build backend/project/test-suite-setup.tsv from archived wave evidence (sources cited); add --setup to gen-test-suite-weights.py; generator test green
- [x] 4.3 Regenerate the tsv with gen-test-suite-weights.py --setup; no missing, no stale rows
- [x] 4.4 After partition per shard from the real build; D5b (a) no-regression and (b) <= 480 s budget checks; write evidence/regeneration.txt and evidence/after-shard-plan.txt (stop and report on a miss)
- [x] 4.5 Commit 3 (hooks green)

## 5. Verification

- [x] 5.1 All touched selftests and checks green; files under ~400 lines
- [ ] 5.2 PASS CONDITION: every PR CI backend leg's test step finishes inside 720 s; recorded (supplementary, labelled PR run) at Delivery
