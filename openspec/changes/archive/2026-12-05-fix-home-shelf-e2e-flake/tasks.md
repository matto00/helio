## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file (scripts/concertino/.concertino.env included); never run env-dumping commands; never copy a tree that contains an env file. Ports/DB values come from workflow-state.md.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; servers stopped with scripts/concertino/stop-servers.sh; test residue removed by exact id.
- [C4] Playwright at most 2 workers TOTAL (never two Playwright runs at once), jest 3 workers, sbt -J-Xmx3g, everything under nice -n 19.
- [C12] Red first: the failing/probe run is recorded and committed as .txt before any implementation code; any guard must be failable by mutation.
- [C13] Scratch/tool output only in the MAIN checkout's .concertino/scratch/HEL-1850/; TMPDIR for git hooks = /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1850.
- [C15] No cause-specific fix unless the base is shown red under a named reproducing condition; otherwise ESCALATE (instrument-only / hel1633-analogue / halt). Green AC loops count only beside a base comparison under the same condition.
- [C14] Lane-private DB helio_hel1850; DATABASE_URL exported in the SAME command as start-servers.sh, every Playwright run, every e2e cleanup and every DB-touching jest/hook run.

## 1. Probe (no fix yet)

- [x] 1.1 FIRST download the HEL-1633 `playwright-report-shard-3` (run 47501717636, expires 2026-12-12; read-only `gh api`) into the main checkout's `.concertino/scratch/HEL-1850/`, plus that attempt's `e2e-runner-shard-3`. Summarise the trace: commit -> JS modules -> grid/skeleton mount -> `/api/dashboards*` request/response timing.
- [x] 1.2 Same-variant explanation: cite the design-gate evidence (`.concertino/scratch/HEL-1850/skeptic-art/`: warm worker, warm Vite, saturated runner, 0.16-0.35 s overlap with `dbf1440light`); do NOT re-derive, and do not treat "fresh worker / cold Vite" as live. Check whether `seedPipelineRuns` is synchronous.
- [x] 1.3 Local reproduction per design.md Decision 1 with the diagnostic recorder (commit, Home mount, `/api/dashboards` issue/response time + body length, dashboards status): try (i) whole-machine contention (spec at `--workers=2` plus a fixed bounded CPU load, within the 3-4 worker cap, `nice -n 19`), (ii) CI-order replay so `dbf1280light` overlaps `dbf1440light`, (iii) combined, optionally plus 4x CDP throttle. Record every condition tried with runs/failures in a committed `.txt`. Determine which of (a)-(d) occurs.
- [x] 1.3a If NO condition makes the base red: stop and raise an `ESCALATION` (options `instrument-only`, `hel1633-analogue`, `halt`) — do not write a cause-specific fix.
- [x] 1.4 Decide, with evidence (the HEL-1633 trace), whether `hel1633-panel-grid-ready:60` shares the mechanism.

## 2. Fix

- [x] 2.1 Implement the fix at the probe-confirmed cause (spec/helper, or Home product code with a red-first, mutation-failable unit test and a `home-page` delta). Any longer wait is bounded and carries a message naming what was late.
- [x] 2.2 If HEL-1633 shares the cause, fix it in the same way; otherwise write the evidence-backed "not shared" note for the PR.
- [x] 2.3 Mutation check: revert the fix (or reintroduce the race) under the probe conditions and show the spec goes red again; record as `.txt`.
- [x] 2.4 No file created or grown past ~400 lines (split if so).

## 3. Verify

- [x] 3.0 Discriminating comparison: under the reproducing condition from 1.3, base failure count vs fix failure count (same number of runs), recorded as `.txt`.
- [x] 3.1 The HEL-1850 spec file passes 20 sequential runs locally (`--workers=2`, `nice -n 19`), recorded as `.txt`. Also record the base's result under the same loop; if the base also passes, label the loop non-discriminating in the PR.
- [x] 3.2 The same spec file passes 5 runs under 4x CPU slowdown, recorded as `.txt` (same base-comparison rule as 3.1).
- [x] 3.6 AC3: the PR body states the test is on the driver's C11 known-flake list (one rerun) until this merges, and that this PR does not change that list.
- [x] 3.3 If HEL-1633 is folded in: the same 20x + 5x bar for `hel1633-panel-grid-ready.spec.ts`.
- [x] 3.4 The three sibling `hel1665-home-phone-stability-*` parts pass once each if a shared helper changed.
- [x] 3.5 lint, typecheck, format:check, and (if product code changed) the affected jest suites pass.
