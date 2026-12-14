## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 00f2dfed681dbda22aa8d5907cff3b2145c27665 (main tip; change dir untracked, no code yet).

### What I verified (with evidence)

- **Premise.** `frontend/src/features/ask/ui/AskDrawer.tsx:40` passes the literal `title="Ask about this panel"` to
  `BottomSheet`; `AskPanel.tsx` sets no title. `usePanelAskState.ts` holds only `open/dashboardId/panelId/restoreFocusSelector`.
- **Modal/BottomSheet mechanics (D4).** `BottomSheet.tsx:19-20,117-120` forwards `title: ReactNode` and `ariaLabel` to
  `Modal`. `Modal.tsx:249` sets the dialog's `aria-label` to `ariaLabel ?? (typeof title === "string" ? title : undefined)`;
  `Modal.tsx:265-267` renders `{title}` inside `<h2 class="ui-modal__title" aria-live="polite">` with no attribute
  passthrough. So the heading cannot get a `title` attribute without touching `Modal`; D4's fallback
  (`<span title={full}>{full}</span>` as `title`, plus `ariaLabel={full}`) is the only path that keeps `Modal` untouched,
  and it works: the dialog's name is the plain string, the heading's name is the span's text, and `-webkit-line-clamp`
  on the `h2` clamps its inline child.
- **Store source.** `state.panels.items` (`panelsSlice.ts`) is read by panel id elsewhere (`panelPageThunk.ts:104`,
  `usePanelSortFilter.ts:166`); `Panel.title` is required, 1..160 (`schemas/panels/panel.schema.json:17-20`). Ids are
  unique, so a lookup by `panelId` is safe even in the dashboard-switch window where `items` may hold another
  dashboard's panels (the drawer only mounts for the selected dashboard, `App.tsx:268-277`). A string selector result
  does not cause spurious re-renders.
- **HEL-2055 non-regression.** The archived design (`2026-12-13-check-panel-ask-close/design.md`) pins that `closeAsk`
  keeps `panelId`/`dashboardId` so `App.tsx` keeps `AskDrawer` mounted with `open=false` through the exit. This plan
  changes neither `usePanelAskState.ts` nor `App.tsx` and derives the title on render, so the mount condition and
  `usePanelAskState.test.tsx` are untouched. Modal's open/close effect depends on `[open]` only (`Modal.tsx:122-152`), so a
  title change while open does not re-run `showModal`/focus capture. Sound.
- **D1-D3 vs DESIGN.md and precedent.** The ticket explicitly delegates the wording and layout ("This ticket decides the
  exact wording and layout"), so this is not an owner escalation. Precedents exist for each choice: quoted name in a
  dialog title (`DashboardShareDialog.tsx:96`, `PipelineShareDialog.tsx:94` `Share "<name>"`), a sheet title naming its
  item because the sheet hides it (`MovePicker.tsx:161`, "Move <name> to", rationale at `:35-36`), two-line clamps paired
  with `line-clamp` (`PanelContent.layout.css:236-237`, `ImagePanel.css:35-36`), and DESIGN.md's ellipsis-with-full-text
  rule (DESIGN.md:861-863). The fallback (D2) matches the entry label the user just pressed. Settled by precedent.
- **e2e locator list (task 2.2).** `grep -rn "Ask about this panel"` over `e2e/` and `frontend/src`: the only DIALOG-name
  uses are `e2e/support/hel1746-ask-ui.ts:165`, `e2e/hel1781-ask-shared-dashboard.spec.ts:116` and
  `e2e/support/modalScrollExtent/cases.ts:276`, exactly the three the design names. Every other hit is a menuitem/button
  label (hel1773 x3, hel1746-ask-ui.ts:183/198, hel1781:122/125, cases.ts:275), which stay. Playwright's default `name`
  match is a case-insensitive substring, so the three dialog locators would indeed fail against `Ask about "Orders"` and
  must change. In jest, the only title assertion is `AskDrawer.test.tsx:67`, whose panel `pn-1` is not in the store,
  so it remains a valid fallback assertion. List is complete. `hel1746-ask-ui.ts:169` already exports
  `ASK_PANEL_TITLE = "Orders"`, so an exact `Ask about "Orders"` locator is available there.
- **Would the tests go red.** The unit heading/accessible-name assertion is red against the current literal. A rename
  test driven by a panels-slice action is red against any title frozen at open. The e2e two-line height bound: by my
  estimate (16px semibold `--text-base`, md dialog 540px minus `--space-5` padding, gap and close button, about 456px of
  text) a 160-char worded title runs to about 3 lines at desktop and about 5 at 390px, so removing the clamp should go
  red at both widths, but see note 3.

### Verdict: CONFIRM

### Non-blocking notes

1. D4 leaves "the executor picks whichever keeps Modal untouched". Verified above: Modal has no heading-attribute
   passthrough, so only the `<span title>` + `ariaLabel` option qualifies. The executor should take that path and say so;
   D3's "the heading gets the full string as its `title` attribute" means the span inside the heading.
2. Pair `-webkit-line-clamp: 2` with the standard `line-clamp: 2`, as every existing clamp in the repo does
   (`PanelContent.layout.css:236-237`, `ImagePanel.css:35-36`).
3. Make the e2e clamp check non-vacuous: at each width, also assert that the title actually overflows (heading
   `scrollHeight > clientHeight`) before asserting the ≤ 2-line height, and record a red run with the clamp rule removed
   (C12). Include one long unbroken token in the fixture title so `overflow-wrap: anywhere` is exercised too. The
   "no wider than without it" check is likely a weak guard (the dialog has a fixed max width); fine to keep, but don't
   count it as proof.
4. The rename unit test should change the title through a real panels-slice action/store dispatch, not by re-rendering
   with a new prop, so a title captured at open goes red.
5. The design cites DESIGN.md's list-id truncation rule but drops its third part (a tab stop that un-clips on focus). For
   a dialog heading that's reasonable, but on a phone the `title` tooltip is unreachable, so a sighted touch user sees only
   the clamped two lines. That's enough to identify the panel. The DESIGN.md sentence (D6) should say the tooltip is for
   desktop and the accessible name carries the full title everywhere, rather than implying a full-text reveal on every
   surface.
6. The heading's `aria-live="polite"` (Modal.tsx:265) means a rename while open gets announced again. That is acceptable
   and arguably correct; no action needed.
