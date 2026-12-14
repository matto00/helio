## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 44f138933424644f9d49e40d8eeb92289d61c4d5. The base was resolved live with resolve-review-base.sh as
3306a9a56a8c23f813ce62b8b8e64ae65d8189db (origin/main). The diff runs `git diff BASE...HEAD`: 21 files, +598/-9.

### What I verified (with evidence)

- **AC1, the title names the panel; wording, layout and shortening are decided.** `AskDrawer.tsx` reads
  `state.panels.items` by `panelId` on every render and passes `askPanelTitle(...)`. The result is
  `Ask about "<trimmed title>"`, and `askPanelTitle.ts` is 8 lines. It goes in as the `title` (a span with a `title`
  tooltip) and as `ariaLabel`. `ask.css` clamps `.ask-drawer .ui-modal__title` to two lines using layout properties
  only, with no hard-coded colour, spacing or type values.
  Checked in the running app (my own servers, lane DB helio_hel2053, port 7485):
  - Light, 1280 px, 160-char title: the dialog `aria-label`, the heading text and the span `title` are all the full
    string. The heading's clientHeight is 42 against a scrollHeight of 83 (line-height 20.8 px). The dialog is 540 px
    wide and the text ends in an ellipsis. Screenshot:
    /home/matt/Development/helio/.concertino/runs/HEL-2053/evidence/.concertino/scratch/HEL-2053/skeptic-light-desktop-long.png
  - Dark, 1280 px, "Orders": one line reading `Ask about "Orders"`, with the close button aligned. Screenshot:
    .../skeptic-dark-desktop-short.png
  - Dark, 390 px sheet, 160-char title: clientHeight 42 against scrollHeight 125. The sheet is 390 px and the
    document scrollWidth is 390, so nothing overflows sideways. Screenshot: .../skeptic-dark-390-long.png
  - Light, 390 px sheet, "Orders": one line, and the grab handle and close button are intact. Screenshot:
    .../skeptic-light-390-short.png

  Design judgment: the quoted-name shape matches `Share "<name>"`. The heading keeps Modal's type scale and tokens,
  the clamp sits under the close button without pushing it, and light and dark match. Nothing is off-pattern.
- **AC2, an untitled panel gets a sensible label.** I reproduced the evaluator's claim myself. I exported my dashboard,
  set every panel title to `"   "`, and `POST /api/dashboards/import` returned 201. In the imported dashboard, the
  drawer's heading and `aria-label` both read "Ask about this panel". The unit tests cover "", whitespace, null and
  undefined.
- **The accessible name follows the visible title.** `ariaLabel={fullTitle}` comes from the same string as the visible
  heading. The jest rename test dispatches a real `accumulatePanelUpdate` and asserts that the heading and the
  `aria-label` both update.
- **HEL-2055 close behaviour does not regress.** The title is derived from the panel state and never stored, and
  `usePanelAskState.ts` and `App.tsx` are untouched. In the app, Escape on desktop closed the dialog and returned focus
  to the panel's actions button. The X button also closed it. At 390 px, Escape closed only the ask sheet: the panel
  detail modal stayed open and focus returned to its "Ask about this panel" button. The ask jest suites pass.
- **Gates, re-run at HEAD (after the origin/main merge):**
  - `npm run lint`, `typecheck`, `check:e2e-types`, `format:check`, `check:e2e-evidence-paths` and `check:openspec`
    all exit 0 or report clean.
  - jest on features/ask plus the PanelCardHeader.ask and PanelDetailModal.ask suites: 12 suites, 88 tests, all pass.
  - `e2e/hel2053-ask-title-names-panel.spec.ts` at HEAD (the evaluator ran it before f0383a730 changed its phone
    opener): 4 passed. It ran on the lane DB with 2 workers, and its own teardown deleted its 4 users.
  - For the hel1746, hel1781 and hel1774 specs I rely on the evaluator's pasted run (eval1-e2e.txt: 27 passed,
    4 skipped by design, 0 failed). The origin/main merge did not touch the support files they use; only a comment
    changed in playwright.config.ts.
- **Red evidence.** The unit red is self-authenticating: the old literal cannot produce the quoted name. The re-recorded
  e2e red (clamp selector mutated) fails only the clamp poll in all 4 tests. That fits my measurement: without the
  rule, scrollHeight is 83 or 125 against a 2-line bound of about 42.6. The red was committed as .txt alongside the
  implementation because the hook's typecheck refuses a commit that imports a missing module, which lane brief C12
  allows.
- **Fix-in-PR file length.** The largest touched files are hel1781 at 326 lines, cases.ts at 296, hel1746-ask-ui.ts at
  213 and the new spec at 101. None is over about 400. DESIGN.md gained 3 lines of prose on an already-large doc,
  which is not a code file.
- **e2e locator coverage.** A grep finds no remaining dialog locator named "Ask about this panel". The remaining hits
  are menu items and buttons that intentionally keep that label.

### Verdict: CONFIRM

### Non-blocking notes
- The console showed one `GET /api/dashboards/undefined/panels` 404 during my session's navigation (login, then a
  redirect to the dashboard). This diff adds no fetch, so it is unrelated; it may be worth a look outside this ticket.
- The evaluator already raised this as out of scope: import accepts blank panel titles that create and PATCH
  normalise, and the actions button for such a panel is then named " panel actions".
- Cleanup: my throwaway user was deleted by exact id (verified with a count of 0). The servers were stopped with
  stop-servers.sh and the ports are free.
