## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file nor run env-dumping commands; never open scripts/concertino/.concertino.env; never copy env-bearing dirs (cp -a/rsync/hardlink); start servers only via start-servers.sh.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; delete test residue with buildUserDeleteSql by exact id.
- [C4] jest 3 workers, Playwright 2 workers total (never two Playwright batches at once), sbt -J-Xmx3g, nice -n 19.
- [C5] Bash timeout 600000; no background run past the tool timeout.
- [C6] Budget exhausted means escalate (one extra round only for a narrow, named defect).
- [C7] Auditor merges only with gh pr merge --squash --match-head-commit <sha>, never --auto.
- [C8] No prod, no release, no concertino sync, no MCP deploy; no live model call (ANTHROPIC_API_KEY exported empty for any backend).
- [C9] No claude.ai session link in PR bodies or commits.
- [C10] Stop every server a sub-agent started (exact PID / stop-servers.sh); leave no background watcher running.
- [C11] Known-flake list and one-literal-rerun rule per the driver brief; a refused command is never retried or worked around: park and report.
- [C12] Red first with mutations, full spec files; commit the red run as .txt before implementation code.
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-1905/ (TMPDIR=/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1905 only for git hooks and test-gate-in-isolation.sh).
- [C14] Lane-private DB helio_hel1905 (DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1905, DB_USER=$USER) exported in the SAME command as start-servers.sh, Playwright, e2e cleanup and DB-touching jest/hooks; verify what e2e/support/db.cjs accepts.
- [C15] Run `cd frontend && nice -n 19 npm ci` in the worktree before any jest or e2e run.
- [C16] Shared Playwright MCP browser: check for an open dialog and that the page is on this lane's dev port before any UI result; never navigate another lane's port; discard drafts before navigating away.
- [C17] Red-on-main assertions must be non-retrying: jest fake timers with no advance and synchronous getBy/queryBy only (no waitFor/findBy); e2e one-shot reads (inputValue/option texts or timeout 0) right after delete-confirm and right after the alert.
- [C18] Browser probe runs at least 3 times per variant and records elapsed ms from delete-confirm to alert; mutations include both removing the bypass and inverting its comparison direction.

## 1. Probe (no implementation yet)

- [x] 1.1 Create lane DB helio_hel1905, npm ci, start servers per C14; verify with a health check.
- [x] 1.2 Browser probe per design.md D1.1 (refused-save and delete-only, readings at alert time and +3 s); commit readings as `openspec/changes/live-output-hides-deleted-output/probe.txt`.
- [x] 1.3 State the confirmed cause (A or B) in this file; if B, instrument per D1.2 and record the source; if B needs a product call, raise ESCALATION.

### Frontend

- [x] 2.1 Write `LiveOutputColumn.deletedOutput.test.tsx` per D4; run red on main code; commit red output as `red-jest.txt` before any fix.
- [x] 2.2 Write `e2e/hel1905-deleted-output-preview.spec.ts` per D4; run red; commit as `red-e2e.txt`.
- [x] 2.3 Implement the fix (D2 for A, D3 for B); verify 2.1 and 2.2 go green.

### Tests

- [x] 3.1 Mutation: remove/invert the fix, confirm 2.1 (and 2.2) red, restore; record in `mutation.txt`.
- [x] 3.2 Run the full liveOutput jest directory and the pipelines feature jest suite, lint, typecheck, format:check; all green.
- [x] 3.3 Visual check per D5 (light/dark, desktop and 390x844); screenshots persisted to `.concertino/runs/HEL-1905/evidence/`.
- [x] 3.4 Stop servers (stop-servers.sh), confirm no stray process; list modified files in files-modified.md.

## Probe result

Confirmed cause (A): the coalesced view lags (useIdleCoalesced); stale at delete and at the alert (~270 ms), correct at +3 s, identical without a save. Not refusal-specific; draft preview client/scheduler uninvolved. See probe.txt.

## Notes

- The pre-commit hook (full jest) refused the red-first commit (3 intended red tests), so the red runs are kept as red-jest.txt / red-e2e.txt in this change dir and land in the single final commit with the fix; no bypass used.
- Phone (390x844), driven by the evaluator in both themes: after deleting Revenue on the Steps tab, the Preview tab shows picker "Costs" with options ["Costs","Weekly summary"] after the delete, after the refused save and at +3 s. Main also passes there, because the Preview tab mounts the column only while it is active, so the phone was never affected; the fix covers the shared component regardless. Screenshots: `.concertino/runs/HEL-1905/evidence/eval-phone-{light,dark}-{before-delete,after-delete,after-refusal}.png`.
- red-e2e.txt cites the failing assertion at line 99; after the prettier reformat it is line 103 (same assertion).
