## Standing Constraints

- [C1] Never read, print, source or copy any .env file (scripts/concertino/.concertino.env included); no env-dumping commands; no /proc/*/environ.
- [C2] Red first with a mutation: commit the failing run as a .txt file before implementation code; run full spec files.
- [C3] Lane-private DB helio_hel2053 (JDBC URL + DB_USER) exported in the same command for start-servers.sh, Playwright and every e2e cleanup.
- [C4] jest 3 workers, Playwright 2 workers total, nice -n 19; Bash timeout 600000; no pkill/pgrep/killall, exact PIDs only.
- [C5] All scratch in the main checkout's .concertino/scratch/HEL-2053/; quoted heredocs only; separate Write/Edit calls per file edit.

### Frontend

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; verify it exits zero
- [x] 1.2 Add `frontend/src/features/ask/askPanelTitle.ts` (D1/D2 rule) and its unit test; red first (test before helper)
- [x] 1.3 `AskDrawer.tsx`: read the panel title from `state.panels.items` by `panelId` and pass `askPanelTitle(...)` as the title, full text as tooltip and accessible name (D3/D4)
- [x] 1.4 `ask.css`: two-line clamp on `.ask-drawer .ui-modal__title` (tokens only, D3)
- [x] 1.5 DESIGN.md: one sentence on the ask drawer title in the Bottom sheet paragraph (D6)

### Tests

- [x] 2.1 `AskDrawer.test.tsx`: heading + dialog accessible name from the store, untitled/missing fallback, rename updates title; mutation red run committed as `.txt`
- [x] 2.2 Grep `e2e/` for "Ask about this panel" used as a dialog name; update `e2e/support/hel1746-ask-ui.ts`, `e2e/hel1781-ask-shared-dashboard.spec.ts`, `e2e/support/modalScrollExtent/cases.ts` and any other hit; list them
- [x] 2.3 New fast e2e: desktop and 390 px, accessible name `Ask about "<title>"`, 160-char title clamped to two lines without widening the dialog, full text in DOM
- [x] 2.4 Run the affected e2e specs (hel1746 ask ui, hel1781, hel1774 modal scroll, new spec) against the lane DB; save output as evidence
- [x] 2.5 Verify in the running app: both themes, desktop and 390 px, long title and untitled panel; screenshots to scratch (executor: via the new spec's screenshots of the live app for the long title in both themes at both widths, copied to scratch; an untitled panel cannot be created live, so it is jest-only; the in-app MCP-browser check is in evaluation-1.md)
- [x] 2.6 Lint, typecheck, format and the full frontend jest suite pass via the pre-commit hook
