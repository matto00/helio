# HEL-2030: Audit and deliver the minor redesign branch (flat panels, stories POC, home)

## Description

The owner redesigned parts of the dashboard UI in a live session on 2026-12-08, with subagents writing the code. The work
was on the local branch `task/flat-panels-redesign/design` (7 commits, eb78cdb46..db5c3fba0), never reviewed. This run adopts
that work (merged into this branch at ab97d9fc6, on top of origin/main a4e28f65f) and puts it through the full Concertino
cycle: evaluator, skeptic design and final gates, CI; fixed where needed; delivered as a PR.

What changed on the branch:

- Flat panels: no card background, border or shadow in view mode; edit mode shows a surface and hairline border. Panel
  header controls show only on hover or focus.
- Dashboard tabs: hover covers the whole inactive tab; the active tab gets no hover wash.
- Settings page: one shared layout, swatch + hex colour fields, a paged, scrolling audit history table.
- Canvas style preference (dots, plain, tonal, grain): new `canvas` field on user preferences (backend route validation,
  unknown value 400, `null` clears; schemas), `data-canvas` on `<html>` with a pre-paint script, picker in Settings.
- Edit-mode grid guide: one dot per gutter crossing plus an outer ring, hidden on the dots canvas.
- Charts: tighter ECharts grid margins (`tightenGridEdges`, `outerBounds`).
- Story groups prototype behind the `helio.storyPanels` localStorage flag (same-title adjacent panels merge; rule look; exact
  heights via a derived, never-persisted fractional layout; fullscreen; phone stack; share view; edit-mode group moves
  saving integer member positions only). Stand-in for HEL-2028.
- Home page: icon layout previews, key numbers strip with source dashboard, "Recently changed" feed; quiet headline
  "All quiet: nothing failed or needs you."
- Panel scroll hint: scroll-driven mask shown only on overflow, replacing painted `--panel-surface` covers.
- Inspect footer: "Filter by {dim} = {value}" / "Clear", regular weight, no wrapping.
- Panel body: base `:where(.panel-content)` (zero specificity) with `safe center`; collection grid and timeline layout
  fixes; timeline human-readable dates.
- Dashboard appearance popover restructured; theme presets softened; Flyway V156 rewrites a stored dashboard background
  pair only where it exactly equals an old preset pair (hand-picked colours untouched).
- Pipeline detail: quiet borderless row/card menu trigger, inset from the shaded row edge.
- Sources / Pipelines / Connectors list pages: in-page title removed (shell heading remains); side list "View all" only on
  detail routes.

## Acceptance Criteria

- The full Concertino gate chain (evaluator, skeptic design and final gates) runs on the branch, and every finding is fixed
  or ruled on by the owner.
- Each area above is checked against the running app in light and dark, at desktop and phone widths, including the canvas
  options and edit mode.
- The canvas preference backend change has a contract/seam test proving client and server agree on the field, and its
  schema is in sync (`check-schema-drift` passes).
- The story prototype's flag and boundaries are decided with the owner (ships behind the flag, or removed/hidden until
  HEL-2028); the decision is recorded on the PR.
- The full frontend Jest suite, backend tests and CI pass on the PR.
- Browser (e2e) specs whose text or behaviour changed (Inspect labels, the home headline, the "View all" link, page titles)
  are run and pass.

## Owner Rulings

- 2026-12-08: where the redesign conflicts with existing OpenSpec requirements, the redesign wins and the specs are updated
  to match — unless the conflict surfaces a real gap or bug, in which case fix the issue before reconciling.
- 2026-12-08: preset colours are softened in stored data too, "unless the user picks them" (V156 exact-pair rule).

## Known gaps to triage (fix now or follow up per CONTRIBUTING.md)

- Story edit-mode block: charts can look squashed (edit mode uses whole stored rows).
- Share-view stories show no metric labels (public output meta has no Output name).
- Home previews use one chart glyph for every Output panel (panel list has no Output kind).
- Grain/tonal canvases show holes where components paint `--app-bg` / `--panel-surface` (see HEL-2029).
- Audit table sorting applies only to the current page.
- Home key numbers read "No change" on thin dev history.
- Story merging in home previews and share views depends on the localStorage flag (needs HEL-2028).
- Unverified: phone width for the pipeline menu; page titles with the side nav collapsed.
- 2026-12-08 (planning escalation): owner answered `ship-behind-flag` to "ship it behind the helio.storyPanels localStorage flag, or
  remove/hide it until HEL-2028?"; HEL-2028 replaces the flag with persisted groups.
- 2026-12-08 (planning escalation): agent-merge is allowed once CI, the evaluator and the final skeptic gate pass.
- 2026-12-08: canvas defaults to `plain` for every user, existing users included; dots stay a Settings choice.
- 2026-12-09 (cycle-2 escalation): Home key numbers strip stays ABOVE the shelf; owner accepts the load jump. For an
  account with key numbers, the shelf and run timeline may move down by the strip's own height once it arrives. This is an
  owner-approved exception to the HEL-1665 "timeline does not move on load" rule. Accounts without key numbers still get
  0px movement. The executor's cycle-2 "end of page" placement was rejected.
- 2026-12-09 (cycle-2 escalation): tonal canvas residual accepted. Flat sticky/pinned fills on the tonal gradient may be
  about 1-2% off in light (less in dark). Ship it as a known gap, call it out in the PR, and file a follow-up. No
  background-attachment: fixed, and no change to the gradient.

## Owner ruling 2026-12-09: final gate budget exhausted

The final gate's round 2 (skeptic-final-2.md) refuted HEAD b94c0c219 on the hel1306 bar-width assertion. The ratio check cannot see a plot shrink under 5%. The run had used both of its final rounds. Options offered: proceed-to-delivery, extend-final-gate, halt.

The owner chose "Fix, then deliver":
- the executor adds the right-edge assertion and proves it red;
- the evaluator re-checks;
- delivery proceeds with no third final round.

The e2e seeding fallback the skeptic reported is filed as follow-up HEL-2049.
