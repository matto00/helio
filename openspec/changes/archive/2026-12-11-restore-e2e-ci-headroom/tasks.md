## Standing Constraints

- [C1] A counting after-run leg over 20 min (1200 s job wall), after the remaining intent-preserving cuts, is never delivered as "reported as not met": the executor returns ESCALATION with the per-class table and the owner decides (more-legs, accept, halt). An after set with no EPYC 7763 / 8370C leg proceeds, stated as unobserved, with the 7763 figure labelled a projection.

## Lane rules (driver brief, binding on every agent)

- No `.env` file is ever opened, grepped, sourced, copied or printed (including `scripts/concertino/.concertino.env`);
  no env-dumping commands; no `/proc/*/environ`. Ports and DB values come from workflow-state.md.
- Quoted heredocs only (`<<'EOF'`); file edits by separate Write/Edit calls (no python/perl/sed in-place, no
  redirects into the change dir); no shell pipes or redirects on test runs (save evidence with Write).
- No pkill/pgrep/killall; stop by exact PID; servers only via start-servers.sh / stop-servers.sh.
- jest 3 workers, Playwright 2 workers total (one Playwright batch at a time), `nice -n 19`, sbt `nice -n 19 sbt
  -J-Xmx3g`; Bash timeout 600000; nothing backgrounded past the tool timeout.
- Scratch and tool output in `/home/matt/Development/helio/.concertino/scratch/HEL-2087/` only (TMPDIR for hook runs:
  `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2087`); no repo
  tree copies (use `git worktree add --detach`, then `git worktree remove`).
- Any local e2e run uses the lane DB `helio_hel2087` with `DATABASE_URL` exported in the same command (JDBC form
  `jdbc:postgresql://localhost:5432/helio_hel2087?user=$USER` for the backend; verify what `e2e/support/db.cjs`
  accepts), `cd frontend && nice -n 19 npm ci` first.
- Red first, committed as `.txt` before the implementation; full spec files only.
- CI: an unlisted failure unrelated to the diff gets ONE literal `gh run rerun --job <id>`, named in the PR; a second
  parks. Measurement reruns (D5) are whole-run `gh run rerun <runId>`, named as measurement reruns. Known flakes are
  listed in the driver brief (C11). A permission refusal parks; never retried in another shape.
- Do not edit the `frontend` or `frontend-jest` jobs. No prod, release, `concertino sync` or MCP deploy. No session
  link in commits or PRs. Never write the file-length cleanup epic's id anywhere.

## 1. Red: the leg-count guard fails on a mismatch

- [x] 1.1 Re-derive the leg-count site list (design D1) with `git grep` and record each hit as count / not-a-count in
  `openspec/changes/restore-e2e-ci-headroom/sites.md`; confirm whether "The e2e job has 8 legs" exists in the repo.
- [x] 1.2 Edit `ci.yml` e2e matrix to 12 legs and `max-parallel: 12` with `DEFAULT_E2E_LEGS` still 8; run
  `npm run check:e2e-shard:selftest`; save the failing output as `red-selftest-matrix.txt` in the change dir.
- [x] 1.3 Second mutation: constant 12, `max-parallel` 8; save the failing output as `red-selftest-maxparallel.txt`.
- [x] 1.4 Commit the red evidence (with ci.yml at 12/12 and the constant at 8, or, if the hook refuses that commit,
  the `.txt` files only, stating so).

## 2. 12 legs

- [x] 2.1 Set `DEFAULT_E2E_LEGS = 12`; matrix `[1..12]`, `max-parallel: 12`; selftest green.
- [x] 2.2 Update every count site from 1.1 (ci.yml comments line-neutral, `playwright.config.ts`, `e2e/README.md`,
  `MISTAKES.md`, script usage text), citing HEL-2087; broad zero-hit grep recorded in `sites.md`.
- [x] 2.3 `DEV_PORT=7519 node scripts/e2e-shard.mjs plan` shows 12 legs; record per-leg weighted seconds.
- [x] 2.4 (actionlint is not installed here: not run; ci.yml parses in the selftest's js-yaml load, 1007 lines) `actionlint` on ci.yml if available (else say so); ci.yml line count <= 1007.

## 3. Weights

- [x] 3.1 Pick the 5 most recent qualifying main runs (design D3) and download their attempt-matched
  `playwright-json-shard-*` artifacts into scratch.
- [x] 3.2 Generate the current test list and regenerate `e2e/shard-weights.tsv` with `weights --legs 8 --list`;
  record the stderr names and the added/removed/changed rows.
- [x] 3.3 `plan` (12) after regeneration: per-leg weighted seconds and remaining `defaulted` files.

## 4. Per-leg cost profile

- [x] 4.1 Setup sub-step timings from the job logs of the same runs, per CPU class, into `profile.md`.
- [x] 4.2 Heaviest 15 spec files and the driver-named variable specs, median and max/median, into `profile.md`.
- [x] 4.3 For each cut candidate: taken (with diff, full-file before/after local runs and measured effect) or not taken
  (reason). Default is no cut.

## 5. Measurement

- [x] 5.1 `measurements.md`: the before set in the spec's shape (per-run slowest and mean leg, per-leg CPU, per-class
  table with success / failure / cancelled counted separately) from the planning measurement, plus design D5a's
  before per-leg median/max tables (whole leg and test step), the 5-run and 25-run before imbalance, and the named
  unmet/not-like-for-like clauses.
- [x] 5.2 Merge origin/main into the branch, push, and open a DRAFT PR (design D5) so CI runs; run the after set:
  >= 5 counting attempts of that head or 8 attempts total, per-class table, queue delays, imbalance; record the
  measured commit sha and the PR number in `measurements.md` and workflow-state.md.
- [x] 5.3 After per-leg median/max tables (12 legs, whole leg and test step) and the after imbalance (design D5a).
- [x] 5.4 Apply design D5b: state whether the after set saw EPYC 7763 / 8370C legs; the AC3 verdict per class; if any
  counting after leg is over 1200 s after the remaining D4 cuts, STOP and return `ESCALATION` with the per-class table
  (options more-legs, accept, halt). Never mark the change done with a leg over 20 min and no owner ruling.
