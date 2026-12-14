## Context

`AskDrawer.tsx` (mounted once in `App.tsx`, HEL-2031) passes the literal `title="Ask about this panel"` to the shared
`BottomSheet`, which composes `Modal`. `Modal` renders the title in `<h2 class="ui-modal__title">` and, when `ariaLabel`
is not given, uses the string value of `title` as the dialog's accessible name. The drawer knows only `dashboardId` and
`panelId` (`usePanelAskState.ts`); panel titles live in the Redux panels slice (`state.panels.items`), which holds the
selected dashboard's panels — the drawer only mounts for the selected dashboard. Panel titles are 1..160 characters
(`schemas/panels/panel.schema.json`; the backend refuses a blank title on create/update), but an imported or legacy
panel, or a panel missing from the store (reload, deletion while open), must still render a label.

Precedents for a named dialog title: `DashboardShareDialog`/`PipelineShareDialog` (`Share "<name>"`),
`MovePicker` (`Move <name> to`), `EditConnectorModal` (`Edit <name>`). DESIGN.md (list table ids) truncates a value
that can outgrow its box with an ellipsis while keeping the full text in the DOM and a `title` tooltip.

HEL-2055 (2026-12-13-check-panel-ask-close) pinned that closing the ask keeps its panel in state, so the drawer stays
mounted through its exit animation. This change must keep that: the title is derived, never stored in ask state.

## Goals / Non-Goals

**Goals:** the drawer/sheet heading and the dialog's accessible name identify the panel; long titles stay readable
in the header at 540 px and 390 px; an untitled/unknown panel still gets a sensible label.

**Non-Goals:** entry-point labels (⋮ menu item, detail-modal button), the Output sheet's ask section, any change to
`Modal`/`BottomSheet` used by other dialogs, backend or schema changes.

## Decisions

**D1. Wording: `Ask about "<title>"`, as the title (no subtitle).** Matches the share dialogs' quoted-name shape, keeps
one header line instead of adding a subtitle row to a 540 px dialog and a phone sheet header that also carries the grab
handle. Quotes separate the user's text from ours (a title like "this panel" or "Revenue?" still reads clearly).
Alternative rejected: title "Ask" + subtitle with the panel name — two lines of chrome for one fact, and the accessible
name would become "Ask", losing the panel.

**D2. Untitled or unknown panel → "Ask about this panel".** A title that is blank after trimming, or a `panelId` not in
`state.panels.items`, falls back to today's label. There is no name to show, and inventing one ("Untitled panel")
would not help the reader find it either; the fallback is honest and matches the entry-point label they just pressed.

**D3. Long titles: visual two-line clamp, full text kept.** In `ask.css`, scoped to `.ask-drawer .ui-modal__title`:
`display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; overflow-wrap: anywhere;
min-width: 0`. Two lines, not one, because at 390 px a single line would cut most real titles to a few words. The
heading also gets the full string as its `title` attribute (tooltip on desktop), and the dialog's accessible name is the
full string (Modal's default from a string `title`), so a screen reader never hears a truncated name. No JS character
truncation (it would cut mid-grapheme and differ from what the box shows). The quote characters are part of the same
string, so a clamped title ends `…` without its closing quote; acceptable (the open quote still marks the name).

**D4. Where the title comes from.** A pure helper `askPanelTitle(panelTitle: string | null | undefined): string` in
`frontend/src/features/ask/askPanelTitle.ts` (D1/D2 rule, unit-tested). `AskDrawer` reads the panel's title with
`useAppSelector` from `state.panels.items` by `panelId` (so a rename while open updates the title) and passes
`askPanelTitle(...)` as `title`. `App.tsx` and `usePanelAskState.ts` are unchanged (App.tsx is 387 lines; it must not
grow past ~400). If `Modal` exposes no way to set the heading's `title` attribute, render the `title` prop as a
`<span title={full}>{full}</span>` and pass `ariaLabel={full}` so the accessible name stays the plain string; the
executor picks whichever keeps `Modal` untouched and states which.

**D5. Tests and locators.** Unit: `askPanelTitle` cases (normal, whitespace-only, empty, null/undefined, 160-char);
`AskDrawer.test.tsx` asserts the heading and the dialog's accessible name carry the panel's title from the store, the
fallback for a panel missing from the store, and a rename updating the title. e2e locators that find the dialog by the
exact name "Ask about this panel" (`e2e/support/hel1746-ask-ui.ts`, `e2e/hel1781-ask-shared-dashboard.spec.ts`,
`e2e/support/modalScrollExtent/cases.ts`) switch to the panel-named title (or `/^Ask about /` where the panel title is
not at hand). One e2e (new small spec, keep it fast) checks at desktop and 390 px that the dialog's accessible name is
`Ask about "<title>"`, a 160-char title is clamped to two lines (heading height ≤ 2 × line-height + 1 px) without
widening the dialog, and the full text is in the DOM.

**D6. DESIGN.md.** One sentence in the Bottom sheet paragraph: the ask drawer is titled `Ask about "<panel title>"`
(fallback "Ask about this panel"), clamped to two lines with the full name in the tooltip and accessible name.

## Risks / Trade-offs

- `-webkit-line-clamp` is supported by every browser we target (Chromium, WebKit, Firefox); without it the title
  simply wraps.
- Renaming e2e locators risks missing one: the executor greps `e2e/` for every `"Ask about this panel"` used as a
  dialog name (menu-item/button names stay unchanged) and states the list.

## Planner Notes

- Self-approved: wording (D1), fallback (D2) and clamp (D3) follow existing precedents (share dialog title, DESIGN.md
  ellipsis-with-full-text rule); no owner escalation needed. A design-gate skeptic may still
  challenge them.
- Self-approved: no spec change to entry-point labels; the `ask-ui` spec gains one requirement for the drawer title.
