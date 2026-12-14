## Standing Constraints

- [C1] All 13 ConfirmInline render sites (12 callers, AgentMemoryList twice) are checked in the running app at 390 px and desktop, light and dark; a caller that cannot be reached is raised to the orchestrator, never substituted by computed-style evidence.
- [C2] Sideways overflow is evidenced by `document.documentElement.scrollWidth <= clientWidth` plus the nearest scroll container's scrollWidth before vs after, never by a row-vs-parent edge comparison alone.

## 1. Frontend: measure and red

- [x] 1.1 Create the lane DB, `npm ci` in `frontend/`, start servers via start-servers.sh with the lane DATABASE_URL; verify `/health` answers on the lane backend port
- [x] 1.2 Record the BEFORE table per design D2 (13 render sites x 390/1280 px x light/dark: row height, per-button line count, pair width at 390 px, page and scroll-container overflow) to `.concertino/runs/HEL-2054/evidence/before-table.md`, plus BEFORE screenshots of the reported caller at 390 px light and dark persisted with persist-evidence.sh; stop and report if any pair is wider than its container at 390 px
- [x] 1.3 Write `e2e/hel2054-confirm-row-narrow.spec.ts` per design D3 (one line box per label, no page overflow, buttons share a top, buttons below the label when wrapped) and commit its red run on unchanged code as a `.txt`; verify the failure names the multi-line labels

## 2. Frontend: fix

- [x] 2.1 Add the mandatory `ui-confirm-inline__actions` pair wrapper in `ConfirmInline.tsx` and the D1 rules in `ConfirmInline.css`; verify ConfirmInline.test.tsx passes and no prop or accessible name changed
- [x] 2.2 Check RemovedPanelStackItem expander tiling at 390 px per design D4; adjust its CSS only if the measurement shows overlap
- [x] 2.3 Add guards (labelled as guards): CSS-text test pinning `white-space: nowrap` on the buttons and `flex-wrap: wrap` on the row, and a component test asserting both buttons are children of `.ui-confirm-inline__actions`; show each failing under its mutation

## 3. Tests and evidence

- [x] 3.1 Run `e2e/hel2054-confirm-row-narrow.spec.ts` green and `e2e/hel2010-source-warning-spacing.spec.ts` green (full files)
- [x] 3.2 Record the AFTER table (same grid as 1.2) to `.concertino/runs/HEL-2054/evidence/after-table.md`; verify no caller's desktop row height or overflow regressed
- [x] 3.3 Capture AFTER screenshots per render site at 390 px and desktop in light and dark, persisted with persist-evidence.sh at capture time and cited by `ref=` in the after table
- [x] 3.4 Run lint, typecheck, format:check and the jest suites touching ConfirmInline and its callers; all green
- [x] 3.5 Stop servers with stop-servers.sh and every process started, by exact PID

## 4. CI finding (cycle 2)

- [x] 4.1 `e2e/hel1605-row-delete-confirm.spec.ts` I19 failed on CI: the stacked pair is left-aligned, so the second press of a double-tap on the list row's Delete (x 316) landed on the row, not on Confirm/Cancel (before: pair beside the label at x 278-335; after: x 32-151). Fixed by keeping the stacked pair at the line end in the sources/pipelines list rows only (`margin-inline-start: auto` on `.ui-confirm-inline__actions` inside `*-list-table__extra-cell`); the spec is unchanged. `e2e/hel2054-confirm-row-narrow.spec.ts` now asserts the pair at the line end for the list-row confirm and left-aligned for the settings confirm.
