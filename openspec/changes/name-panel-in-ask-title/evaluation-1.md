## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: fee017d16b97b9d8b9adae7f8c8cd0a4519b148d (base 00f2dfed6, resolved live via resolve-review-base.sh).
Durable evidence: /home/matt/Development/helio/.concertino/runs/HEL-2053/evidence/.concertino/scratch/HEL-2053/
(eval1-e2e.txt, eval1-light-desktop-long.png, eval1-dark-desktop-short.png, eval1-dark-390-long.png, eval1-light-390-long.png).

### Phase 1: Spec Review — PASS
- AC1 (title names the panel; wording, layout and shortening decided): `Ask about "<title>"`, one title line, two-line
  CSS clamp, full text kept in the DOM, the span tooltip and the dialog's `aria-label` (design D1/D3, spec delta). Met.
- AC2 (untitled panel gets a sensible label): `askPanelTitle` falls back to "Ask about this panel" for blank/whitespace/
  null/unknown. Orchestrator question (d) answered: create normalises a blank title to "Untitled Panel" (verified live:
  `POST /api/panels` with `"   "` stored "Untitled Panel"), but `POST /api/dashboards/import` stores `""` and `"   "`
  verbatim (verified live, lane DB). So a real path produces untitled panels, and I confirmed in the running app (dark,
  desktop) that the imported blank-titled panel's drawer reads "Ask about this panel" with the same accessible name.
- AC3 (checked in the running app, both themes, desktop and 390 px): the executor's screenshots came from its own spec,
  not the running app (orchestrator note c). I did the check myself in the MCP browser on port 7485 (results under Phase 3);
  the AC is now evidenced.
- No AC reinterpreted; tasks all done and matching the diff; no scope creep (Modal/BottomSheet untouched; entry-point
  labels unchanged; no backend/schema change). HEL-2055 keep-mounted behaviour preserved (title derived from the store,
  not stored in ask state; full jest suite green).
- e2e dialog-name locators: the three dialog uses (hel1746-ask-ui.ts, hel1781, modalScrollExtent/cases.ts) are updated;
  menuitem/button labels intentionally unchanged. Skeptic design notes 1-5 applied (span+ariaLabel; `line-clamp` paired;
  overflow asserted before the clamp is credited and a long unbroken token included; rename via a real
  `accumulatePanelUpdate` dispatch; DESIGN.md says the tooltip is desktop-only and the accessible name carries the title).
- CONSTRAINTS C1-C5: honoured in the diff. C2 (red first): the hook's typecheck refuses a commit whose test imports a
  missing module, so the red runs are recorded as .txt in the implementation commit. The lane brief (C12) explicitly
  allows this ("If the pre-commit hook refuses a red commit, keep the red run as .txt evidence and say so"), so it
  satisfies the rule. The .txt files are summaries rather than raw output. I corroborated the e2e clamp red
  independently (self-authenticating): in the running app the heading's unclamped content height (`scrollHeight`) is
  83 px at 540 px dialog width and 125 px at 390 px, against a clamped `clientHeight` of 42 px (line-height 20.8 px). Without
  the rule the `clientHeight <= 2*lineHeight+1` bound fails at both widths. The unit red is self-evident: the old literal
  cannot produce `Ask about "Revenue by month"`.

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH:
- `npm run lint`: exit 0. `npm run format:check`: clean. `npm run typecheck`: exit 0. `npm run check:e2e-types`: exit 0.
- `npm test` (3 workers, nice): root 133 suites / 1373 tests pass; frontend 1205 suites / 12242 tests pass.
- `npm --prefix frontend run build`: exit 0.
- Extra: check:openspec, check:tokens, check:e2e-evidence-paths, check:e2e-user-cleanup all clean.

Code:
- CONTRIBUTING / DESIGN [mechanical]: no violations. `ask.css` adds no raw values (layout properties only, no colour,
  spacing or type literals). Touched-file sizes: AskDrawer.tsx 59, AskDrawer.test.tsx 134, ask.css 83,
  hel1746-ask-ui.ts 213, hel1781 spec 326, cases.ts 296, new spec 101. None crosses ~400 (DESIGN.md was already 2215
  and grew by 3 lines of prose).
- DRY/modular: a pure 8-line helper with its own unit tests; the selector reads `state.panels.items` by id. No
  over-engineering, no dead code, no untyped escape hatches.
- Tests meaningful: the unit tests would catch a frozen-at-open title (real slice dispatch) and a lost accessible name. The
  e2e asserts overflow before crediting the clamp (non-vacuous) and the full name as accessible name and tooltip.

### Phase 3: UI Review — PASS
Servers: keyless backend via `scripts/e2e-backend.sh lane-start` (ANTHROPIC_API_KEY empty, lane DB helio_hel2053),
frontend via start-servers.sh (reused the healthy backend); `assert-phase.sh servers` PASS; both stopped afterwards with
stop-servers.sh (ports confirmed free).

e2e (orchestrator note b), one run, 2 workers, lane DB, keyless backend: hel2053 new spec (4), hel1746-ask-ui-dashboard-drawer,
-output-sheet-and-narrow, -viewer-free-and-errors, hel1781-ask-shared-dashboard, hel1774-modal-scroll-dashboard-dialogs:
**27 passed, 4 skipped, 0 failed** (eval1-e2e.txt). The 4 skips are the hel1774 suite's own `test.skip` for the
375 px and 390 px viewports in both themes: `ask-drawer` and the group's other cases are desktop-only, so "no modal of group
dashboard-dialogs is reachable". The skip is in `e2e/support/modalScrollExtent/suite.ts`, which this diff leaves
unchanged. These skips are by design and are not a finding.

Running-app check (orchestrator note c), in the MCP browser on port 7485 with a throwaway user:
- Light, 1440: 160-character title: heading clamped to 2 lines (clientH 42, scrollH 83), dialog 540 px, ends in an ellipsis;
  `aria-label`, heading text and span `title` are all the full `Ask about "<160 chars>"`.
- Dark, 1440: "Orders": `Ask about "Orders"` on one line; accessible name identical.
- Dark, 1440, imported blank-titled panel: "Ask about this panel" heading and name.
- Dark and light, 390: sheet heading clamped to 2 lines (clientH 42, scrollH 125), sheet 390 px, document scrollWidth 390
  (no horizontal overflow), close button inside the viewport.
- 768: clamped (42/62), sheet 768 px, no overflow. 1100: clamped (42/83), dialog 540 px, no overflow.
- Accessible name follows the visible title in every case above. Escape closes the dialog; no app console errors (the
  one 404 in the console came from my own seeding script).
- The throwaway user was deleted by exact id via `userCleanupRun.deleteUsersAndFolders`, and the e2e run's own teardown
  deleted its 36 users.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `red-e2e-clamp-removed.txt` reports "2 failed (desktop, phone)", but the committed spec runs 4 tests (light/dark x
  desktop/phone), so the red was recorded against an earlier version of the spec. Either reword it to say so or re-record
  it. My scrollHeight measurements above corroborate the red independently.
- tasks.md 2.5 is ticked as verified "in the running app ... long title and untitled panel", but the executor's screenshots
  came from its own spec. This evaluation now supplies the running-app evidence. Consider rewording the task line so it
  does not overclaim.
- `e2e/hel2053-ask-title-names-panel.spec.ts` `openAskFor` takes `title` but the phone branch hard-codes
  `hasText: "Quarterly revenue"`. Use `title.slice(0, 20)` or similar so the helper honours its parameter.
- Out of scope, worth a follow-up through the orchestrator: `POST /api/dashboards/import` accepts blank/whitespace panel
  titles that create and PATCH refuse or normalise, and such a panel's actions button is then named " panel actions".
