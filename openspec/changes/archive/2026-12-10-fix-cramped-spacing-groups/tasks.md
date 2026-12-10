## Standing Constraints

- [C1] Never read, print or source any .env file or scripts/concertino/.concertino.env; no env-dumping commands; start servers only via start-servers.sh with DATABASE_URL for the lane DB helio_hel2034 exported in the same command.
- [C2] Quoted heredocs only; file edits via separate Write/Edit calls; no python/perl/sed in-place edits; no pipes or redirects on test runs.
- [C3] No pkill/pgrep/killall; stop processes by exact PID and servers with stop-servers.sh; stop everything you started before handing back.
- [C4] Resource caps: jest 3 workers, Playwright 2 workers total and one batch at a time, nice -n 19; Bash timeout 600000.
- [C5] Red first: commit the red run as .txt before implementation, mutation-check each assertion.
- [C6] Scratch only in the main checkout's .concertino/scratch/HEL-2034/; evidence for the PR in .concertino/runs/HEL-2034/evidence/.
- [C7] DESIGN.md tokens only; e2e/hel2010-source-warning-spacing.spec.ts keeps its TLS 8/8 and 12 px assertions and must pass.
- [C8] Steps-list change limited to row/lane styling (HEL-2033 owns the page layout); do not touch the dashboard toolbar or refine dialog (HEL-2032).
- [C9] Any file this change creates or grows past ~400 lines is split in this change.
- [C10] Shared Playwright browser: confirm your own dev port and no open dialog before any UI result; never navigate another lane's page.

## 1. Measure and capture the before state

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci`; start servers on the lane ports with the lane DB; seed fixtures needed for every example (a pipeline with a branch at depth 1 and depth 2, a dataset source with enough fields for the schema pager, an Output panel on a dashboard).
- [x] 1.2 For each of the six examples, measure the relevant boxes with getBoundingClientRect in light and dark, record the numbers in design.md (Context section, a "Measured before" table), and save before screenshots in light and dark to `.concertino/runs/HEL-2034/evidence/`. Record any example already fixed by HEL-2030/2031/2028 with its measurement.
- [x] 1.3 Confirm or correct each root cause in design.md's Context before changing code.

## 2. Red tests

- [x] 2.1 Write the e2e measurement specs (D7), split per area: steps-list lane clearance (depth 1 and 2, selected row and label), button-group heights (schema editor, SQL form, add-source actions), panel header icon boxes, add-source modal gaps.
- [x] 2.2 Run them on the unchanged code, confirm each fails for the measured reason, commit the red run as `.txt`.

## 3. Fixes

- [x] 3.1 Steps list: branch-lane indent clears the parent line (D2).
- [x] 3.2 Schema editor: save button and pager share one height and gap (D3).
- [x] 3.3 Panel header: one icon-button box (D4); check every panel kind and the removed-panel card.
- [x] 3.4 Add-source modal: one vertical rhythm across every source form, SQL tab flex gap (HEL-2050, folded in), helper text gap, field table action column, action row edges (D5).
- [x] 3.5 Update `e2e/hel2010-source-warning-spacing.spec.ts` only for the SQL tab 0 px assertions (HEL-2050); its other assertions stay.

## 4. Sibling audit

- [x] 4.1 Audit the three patterns across the frontend; record each hit in design.md's D6 table as fixed or listed for the PR.

## 5. Verify

- [x] 5.1 Green run of the new specs and of `e2e/hel2010-source-warning-spacing.spec.ts`; mutation check per assertion.
- [x] 5.2 Jest for touched areas, lint, typecheck, format check.
- [x] 5.3 After screenshots of each example in light and dark (desktop, and 390 px for the steps list and modal) to `.concertino/runs/HEL-2034/evidence/`; list before/after pairs in design.md.
- [x] 5.4 Stop servers and any process you started by exact PID.
