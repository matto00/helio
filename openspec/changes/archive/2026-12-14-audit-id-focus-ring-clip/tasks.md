## Standing Constraints

- [C1] Never read, cat, grep, source or print any .env file (including scripts/concertino/.concertino.env); no env-dumping commands; start servers only via start-servers.sh with the lane DATABASE_URL exported in the same command.
- [C2] Quoted heredocs only (<<'EOF'); file edits via separate Write/Edit calls (tasks.md checkboxes included); no python/perl/sed in-place edits; no shell pipes or redirects on test runs.
- [C3] No pkill/pgrep/killall; stop processes by exact PID; stop servers with stop-servers.sh; leave no server, poller or watcher running on hand-back.
- [C4] nice -n 19; jest 3 workers; Playwright 2 workers total, never two Playwright batches at once; Bash timeout 600000.
- [C5] Lane-private DB helio_hel2125 (jdbc:postgresql://localhost:5432/helio_hel2125?user=$USER for the backend; verify what e2e/support/db.cjs accepts) for servers, Playwright and every DB-touching run.
- [C6] Red first: commit the red run (as .txt) before any CSS change; mutations prove the guard can fail.
- [C7] Scratch only in the main checkout's .concertino/scratch/HEL-2125/ (TMPDIR for git hooks: /tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-2125); no repo-tree copies (use git worktree add --detach).
- [C8] Run `cd frontend && nice -n 19 npm ci` before any jest or e2e run. No file created or grown past ~400 lines.
- [C9] Shared Playwright MCP browser: confirm the page is on this lane's dev port and no dialog is open before any UI measurement.

## 1. Probe and prove red

- [x] 1.1 Lane DB helio_hel2125 (create only if missing), `cd frontend && nice -n 19 npm ci`, start servers on the lane DB, and re-probe per design Decision 1 at 390x844 in light AND dark, after a real forward Tab, for EVERY focusable id (long resource id, actor token id; enumerate from `AuditEventTable.tsx`): ring rect vs scroll box client rect vs sticky header bottom per edge, `scrollLeft`/`scrollTop`, `window.scrollY`. Vertical/header case (Decision 1): seed enough rows to overflow the 480 px box vertically, scroll down, Shift+Tab onto an id above the scrollport, measure ring top vs header bottom on current code AND with the handler + scroll-margin but no `scroll-padding-top` (scratch edit, reverted, uncommitted). Save to `evidence/before-measurement.txt`. Confirm cycle 1's finding (actor token id clipped, long id not) holds in both themes; if the actor token id does not clip, stop and report
- [x] 1.2 Update `e2e/hel2125-audit-id-focus-ring.spec.ts` per design Decision 3 (own fresh user, minimal seed with a long resource id and a column-3 actor token id; for each focusable id a real forward Tab (record the path) with a `:focus-visible` assertion and the four-edge ring-inside-scroll-box + below-sticky-header assertion, per-edge log; the long-id check labelled a regression guard and asserting `scrollLeft`/`scrollTop` unchanged across its focus; filler rows for vertical overflow and a scroll-down + Shift+Tab test asserting the ring's top is at or below the sticky header's bottom, labelled per the 1.1 measurement; a 1280x800 geometry recorder whose focused pass also asserts each ring is inside the scroll box and records scroll offsets). Run the full spec file on current code in both themes: the actor token id assertion fails at 390 px. Save the raw runner stdout verbatim (Write tool) as `evidence/red-run.txt` and the 1280 numbers as `evidence/desktop-before.txt`; commit the spec and evidence before any fix code

## 2. Fix

- [x] 2.1 In `frontend/src/features/audit/ui/AuditEventTable.tsx`, give `IdText` an `onFocus` that calls `event.currentTarget.scrollIntoView?.({ block: "nearest", inline: "nearest" })`, with a comment naming HEL-2125 and why (Chromium does not focus-scroll a partly visible target). In `AuditEventTable.css`, add `scroll-margin: var(--space-2)` to `.audit-event-table__id` with a comment (ring reach 2 px + 2 px offset, plus room); add `scroll-padding-top` on the scroll box if and only if the 1.1 vertical measurement shows the ring under the header with the handler and no padding (token or commented `calc()` matching the header height; quote the numbers either way). Keep `outline: var(--app-focus-ring)` and the offset
- [x] 2.2 Add a unit test to `AuditEventTable.test.tsx`: focusing each id calls a stubbed `scrollIntoView` with `{ block: "nearest", inline: "nearest" }`, and focusing with no `scrollIntoView` does not throw. Run it with the existing tests in that file (red without the handler, green with it)
- [x] 2.3 Re-run the full e2e spec file green in both themes; run the mutations of design Decision 3 (remove the `onFocus` scroll; remove the `scroll-margin`; widen the ring with `outline-offset: 12px`; remove `scroll-padding-top` if added, failing the header test), quote each guard failure, then restore; note that double-click text selection on an id still works after a pointer-focus scroll. Save `evidence/green-and-mutation-runs.txt` (state plainly if the scroll-margin mutation does not fail, and what was decided). Cycle 2: mutation (e) added for the 1280 px scroll assertion; the double-click check is the evaluator's measurement, cited in the evidence, not re-run by the executor
- [x] 2.4 Re-measure in the running app at 390 px (both themes, every id's ring fully visible, per-edge numbers, `window.scrollY` unchanged) and 1280 px (geometry and scroll offsets identical to `desktop-before.txt` within 0.5 px); save `evidence/after-measurement.txt` and `evidence/desktop-after.txt`

## 3. Regression guards and docs

- [x] 3.1 Run `e2e/hel2075-audit-table-stable-widths.spec.ts` (light and dark), the HEL-866 contrast-guard specs that visit /settings (find by grep), `frontend/src/features/audit/ui/AuditEventTable.test.tsx` and `frontend/src/theme/focusRingTokenGuard.css.test.ts`, all green
- [x] 3.2 Add one sentence to DESIGN.md's audit-table truncated-value paragraph naming the pattern (Decision 5)

## 4. Gates

- [x] 4.1 lint, typecheck, format:check and the pre-commit hook pass; stop servers with stop-servers.sh and confirm no process you started is still running
