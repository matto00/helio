# Spec/test/DESIGN.md reconciliation research (read-only pass, 2026-12-08)

Audit of HEL-2030 against the OpenSpec specs, e2e specs and DESIGN.md. This is read-only static analysis; I ran no Jest or Playwright. I found no active un-archived change besides `audit-minor-redesign` (it has only `ticket.md` and `workflow-state.md`). `openspec/` and `DESIGN.md` are untouched on this branch. All spec paths are under `openspec/specs/`.

## 1. Specs the redesign contradicts or makes stale

| Spec file:line | Requirement / scenario (quoted) | Area | Verdict |
|---|---|---|---|
| `frontend-dashboard-polish/spec.md:14-16` | "Surfaces use rounded premium styling … `THEN those surfaces use rounded edges, subtle depth`" (covers dashboard and panel surfaces) | 1 | Stale. View-mode panels now have no background, border or shadow. Reword so panels are flat and the edit-mode surface keeps a hairline. |
| `frontend-dashboard-polish/spec.md:47-62` | "Dot-grid overlay is visible across all theme and background combinations", with three scenarios: dark background override, light with no override, light with override | 4, 5 | Stale. The default `canvas` is now `plain` (`DEFAULT_CANVAS`, `appearancePrefs.ts`). The dots appear only when the user picks `dots`. `App.canvas.css` also removes any texture when a dashboard background override is set. The first and third scenarios (dot visible over a background override) are now false. Rewrite as "canvas styles". |
| `workspace-accent-color/spec.md:17` | "all accent surfaces (dot-grid, nav active state, sidebar active, panel hover borders, chart bars…)" | 1, 4 | Stale. The panel hover border is gone in view mode, and the dot field was already neutral and never accent-tinted. Drop "dot-grid" and "panel hover borders". |
| `appearance-preferences/spec.md:11` | "Settings SHALL show an Appearance section … with, in order: Accent, Mode, Type style, Density, Motion … and a non-interactive Theme row marked 'Later'" | 3, 4 | Stale. A Canvas row sits between Motion and Theme (`AppearanceSection.tsx:171`). Add Canvas (dots, plain, tonal, grain) and a `data-canvas` requirement like the existing `data-motion` one. The default is `plain`, with no pre-paint flash. |
| `appearance-preferences/spec.md:5` (Purpose) and `:58-100` | Purpose says "type style, a density and a motion level" | 4 | Stale. It omits the canvas. |
| `audit-events-ui/spec.md` "First-page truncation is visible, not silent" | "show only the first page of results (v1 scope, no pagination controls) … a caption indicating how many of the total events are currently shown" | 3 | Stale. The table is now paged (Prev/Next, "Page N of M", and a "1–50 of 120 events" caption, per `AuditHistorySection.tsx` and its test). The scenario "More events than one page holds" needs rewriting. Not a bug. |
| `audit-events-ui/spec.md` Purpose | "minimal, read-only … surface" | 3 | Minor wording. |
| `home-page/spec.md:39` and `:79-81` | Shelf card shows "a thumbnail of panel boxes drawn from the saved layout (no live data)"; scenario "Thumbnail from layout … shows three boxes in their relative positions" | 8 | Stale. The card is now an icon preview (`IconThumbnail`: soft blocks, one per story, with type icons on large blocks). It falls back to `LayoutThumbnail` when there is no panel list. |
| `home-page/spec.md` (whole file) | No requirement covers the key numbers strip or the "Recently changed" feed. | 8 | Spec gap. Add requirements. The loading-state requirement (`:165-200`) should also say whether the new sections must not shift layout. |
| `home-page/spec.md:177`, `:170-200` and scenarios (the 375px "three lines (one more than the default there)" case, the 605–613px cold-load case, the "40ch" measure case) | Numeric line-count and width claims tied to the old default sentence | 8 | Possible real gap, so verify. The default sentence went from 54 characters ("All quiet: nothing has changed, failed or been missed.") to 39 ("All quiet: nothing failed or needs you."). The claims "default sentence is two lines at 1280 under Mono" and "from 37.8125em wide (605px) the placeholder is held to one line" and the 605–613px swap bound were measured on the old string. Run the e2e specs below. If the thresholds moved, the spec text needs new numbers. |
| `home-page/spec.md:21-34` (Opening line) | "ending 'everything else is quiet' … or a quiet sentence" | 8 | Not stale. It is generic and the new headline satisfies it. |
| `app-shell-rail/spec.md:78` | "Recent groups SHALL … offer a 'View all' link to the section overview and the section's add action" | 14 | Stale. "View all" now shows only when a detail page is open (`ScheduledContextList.tsx`: `openId !== null`). Add the qualifier. This is a plain stale spec. Nothing reaches the list through the link on the list page, and the rail already links there. |
| `page-shell-primitives/spec.md:64-72` | "only `SourcesPage`, `PipelinesPage`, and `SettingsPage` render a title today; each of these three SHALL render that title through `PageHeader`" | 14 | Stale. Only `SettingsPage` still renders `PageHeader`. Sources, Pipelines and Connectors dropped it. |
| `page-shell-primitives/spec.md:90-93` | Scenario "Headers are visually consistent across the three routes that have one" | 14 | Stale. It was already incomplete, since Connectors used `PageHeader` and is not listed. |
| `frontend-data-sources-page/spec.md:11` | "`SourcesPage` is rendered with 'Data Sources' and 'Type Registry' section headings visible" | 14 | Stale. The in-page title is gone, and "Type Registry" was already removed earlier (stale before this branch). The visually hidden shell h1 ("Data Sources") remains, so reword it to that. |
| `blank-category-label/spec.md:44` and `:53` | "the Inspect 'Filter dashboard by <field> = <value>' button … its button reads `Filter dashboard by team = (blank)`" | 10 | Stale. The label is now "Filter by team = (blank)". |
| `panel-cross-filtering/spec.md:22` | "activates its 'Filter dashboard by quarter: Q1' action" | 10 | Stale. Use "Filter by quarter = Q1". The colon form was already inconsistent with the old label. |
| `collection-panel-rendering/spec.md` "A collection Output renders one metric item per loaded row" | "reuse the Metric renderer (large value with optional adjacent unit, label)" | 11 | Minor stale. In the collection, the unit now sits on its own line under the figure (`flex-basis: 100%`), not adjacent. |
| `timeline-panel-rendering/spec.md` scenario "Bound rows render as ordered entries" | "each showing the time value and the event text" | 11 | Minor stale. ISO dates are now rendered as human dates (`formatTimelineTime`, a `<time>` element). Non-ISO values are unchanged. Add a scenario. |
| `pipeline-detail-spine-layout/spec.md:13` | The ⋮ rule: Source and Output card triggers and the selected row's ⋮ are always visible and operable. An unselected row's ⋮ shows on hover or focus. | 13 | Not contradicted. Visibility is unchanged. Only the look changed (borderless, muted, inset). Optional: add one sentence for the quiet look. |
| `actions-menu-keyboard-access/spec.md:13-28` | A host surface may de-emphasize the trigger until hover or focus, but it must remain focusable. | 1 | Consistent. The panel actions use `opacity: 0` (not `display` or `visibility`), they stay in the tab order, and `:focus-within` reveals them. Nothing to change. |
| Panel header controls (hover/focus-only in view mode) | No spec asserts that panel controls are always visible. `panel-duplication/spec.md:18`, `panel-delete/spec.md:18`, `panel-title-edit/spec.md:21` and `panel-body-click/spec.md:36` say only "each panel card has…". | 1 | Spec gap. Add a requirement: hover/focus reveal in view mode; always visible in edit mode and on `(hover: none)`; kept shown while refreshing, while a menu is open, or while a delete confirm is pending. |
| Dashboard tabs hover (2) | `dashboard-tabs/spec.md` has no hover requirement. | 2 | Gap only. Optionally add one. See the `hel1735` test finding below. |
| Dashboard appearance popover and preset hexes (12) | `popover-viewport-fit/spec.md:27-41` and `dashboard-appearance-settings/spec.md` | 12 | No conflict. Neither names the preset hexes, the swatch previews, or the popover layout. I grepped for the old hex values (#1a2035, #ece4d3 and the rest) across `openspec/specs`: no hits. |
| ECharts grid margins (6) | Nothing in specs pins grid margins. `echarts-chart-panel/spec.md:419` ("no overlapping value-axis labels") and `panel-content-sizing/spec.md:138` (minimum-height canvas floors) are the only nearby claims and still hold. | 6 | No conflict. Optional: add a "plot reaches canvas edges, labels stay on canvas" requirement. |
| Scroll-fade mask (9) | `panel-detail-modal/spec.md:205-229` covers the modal's own scroll-fade (a different mechanism). Nothing pins the painted `--panel-surface` covers. | 9 | No conflict. |
| `:where(.panel-content)` with `safe center` (11) | No spec pins the base rule. | 11 | No conflict. |
| Story groups (7) | Behind a localStorage flag and off by default. `mobile-viewer-stack`, `mobile-panel-sizing` and `panel-fullscreen` hold with the flag off. | 7 | No conflict by default. Add a spec only when HEL-2028 ships. |
| User preferences API | No spec lists the preference fields (grep for `typeStyle`, `density`, `canvas` found none outside `appearance-preferences`). | 4 | The new `canvas` field has no spec. Add one with the unknown-value 400 and null-clears rules. |

**Plain stale spec versus real gap.** The only items that could be real gaps are:
- The home line-count and width numbers (row 12 of the table): verify with e2e.
- The default canvas changing from dots to `plain` for existing users: probably deliberate, but worth confirming.
- Grain and tonal canvas "holes", already listed in `ticket.md` (HEL-2029).

Everything else is a plain stale spec, or an absent requirement that should be added.

## 2. Tests asserting old behaviour and not updated on this branch

**e2e (the nine already touched: `hel1392`, `hel1574`, `hel1578`, both `hel1665`, `hel1780`, three `hel588`):**
- `e2e/support/hel1735-feature-hover.ts` (instance "T1 active dashboard tab", lines 83-90, rule `.dashboard-tab__button:hover`, control `.dashboard-tab--active .dashboard-tab__button`). It is used by `hel1735-feature-hover-desktop-hover.spec.ts` (DESKTOP_HOVER entries at lines 69 and 180) and by `…touch-tap.spec.ts`. The active tab now has no hover wash, so the recorded pre-change hover paint will not match. Retarget it to an inactive tab (`.dashboard-tab:not(.dashboard-tab--active)`), or drop or reassert it as "no change on hover".
- `e2e/hel1749-home-opening-skeleton-lines.spec.ts` (widths 320–1280, geometry widths up to 604, "one bar per rendered line"). It assumes the old two-line default sentence in the 431–604px range. Re-run it. The sentence is now shorter, so line counts and widths may differ.
- `e2e/support/homeLoadProbe.ts` (comment at line 6) and the `hel1665-*` specs (already touched for the string only). Their Mono and 605–613px width assumptions were measured on the old sentence. Re-run them.
- `e2e/support/hel1585-document-never-scrolls.ts` (lines 37-62, `heading: "Data Sources" / "Data Pipelines" / "Connectors"`). It is described as "the sr-only heading's section label", so it should still pass. Confirm that the visually hidden shell h1 exists on these routes.
- `e2e/hel1572-appearance-preferences-type-style-saves.spec.ts` (`h1.page-title` at lines 107-140). It runs on `/settings`, which still has `PageHeader`, so it is fine.
- Settings and Appearance selectors (`.appearance__label`, `.appearance`, `.preferences-editor__swatch-row`, `.preferences-editor__add-btn`): all still exist.
- Not run and low risk, but worth a look because panel controls are now `opacity: 0` at rest and the card background is transparent: `state-surface-contrast-guard-*` specs, and any contrast probe that assumes `--app-surface` behind panels.

**Jest.** I found no stale assertions among the tests not touched by the branch, but I did not run the suite.
- `PanelGrid.css.test.ts` (lines 113, 131: `--app-shadow-soft` on lift and resize) is unaffected.
- `elevationTokenGuard.css.test.ts` pins `box-shadow` declarations by file, so run it. `PanelGrid.layout.css` now sets `box-shadow: none` and the hover shadow rule was removed.
- Run the CSS-source tests across panels (`MarkdownPanel.css.test.ts`, `CollectionRenderer.css.test.ts` and `TimelineRenderer.css.test.ts` were touched on the branch; others were not).
- Run the home tests.

## 3. DESIGN.md statements the redesign contradicts (not edited on this branch)

- `DESIGN.md:46-52`, §0.2: "Surfaces are opaque. Cards, popovers, modals, and menus never let the page bleed through. Translucency exists only where the user explicitly opts in…". View-mode panel cards are now transparent by default.
- `DESIGN.md:70-71`, §0.5: "Hairline borders, soft layered shadows". It no longer holds for view-mode panels.
- `DESIGN.md:130`: the Canvas/surfaces ramp describes `--app-surface` as "cards/chrome". Panel cards no longer paint it in view mode.
- `DESIGN.md:134`: `--canvas-dot` is listed as "(neutral dot field)", the page texture. It is now one of four canvas styles (dots, plain, tonal, grain).
- `DESIGN.md:262-264`: "The dot-grid texture is painted only on canvas areas (`.app-content`, auth pages)…". The texture is now user-selectable and defaults to `plain`. Also add the edit-mode grid guide (dots at gutter crossings, hidden on the dots canvas, neutral).
- `DESIGN.md:427-428`: "`--app-shadow-card` (resting cards)… Borders do the separating". Panel cards no longer use it at rest or on hover (`PanelGrid.layout.css`).
- `DESIGN.md:433-437`: the "scroll-fade edge insets" and `useScrollEdges` text (also `:591`, `:674`, `:712-714`) says nothing about the new panel scroll-fade mask (`panelScrollFade.css`). Add it, and note that the mask replaces painted `--panel-surface` covers.
- `DESIGN.md:534-535`: "the same recipes keep their border everywhere else, and especially on panel cards, where it separates a control from busy content". Panel header controls are now hover/focus-only.
- `DESIGN.md:542`: icon-only controls (kebab menus) use `IconButton`. The pipeline spine kebab is now borderless, muted and inset. Add that.
- `DESIGN.md:600-603` and `:1138`: "`.page-title` and `PageHeader` remain the section-page title … do not remove … ahead of that". Sources, Pipelines and Connectors have removed their in-page `PageHeader`. Settings keeps it.
- `DESIGN.md:615-616`: "`/<section>` is an overview: `.page-title` `<h1>` in a `__header`… so switching sections doesn't shift the title". This is false for Sources, Pipelines and Connectors, and the "Verified equal on all five" claim goes with it.
- `DESIGN.md:1056-1060`: "Recent group and a Scheduled group … each links to 'View all'". It is now shown only on detail routes.
- `DESIGN.md:1141-1145`, Home page (HEL-1578): "a shelf of up to four dashboard cards (layout thumbnail, …)". Add the icon previews, the key numbers strip, and the "Recently changed" feed. Also note the quiet headline.
- `DESIGN.md:736-740`: the Inspect "Filter dashboard" button (it names the button). The button now reads "Filter by {dim} = {value}" and the secondary button reads "Clear".
- `DESIGN.md:176-177`: dashboard appearance presets are literal colours. This is fine, but the values are now softened (V156), and `theme.ts` and migration V156 must stay in sync (a test pins them).
- `DESIGN.md:1113-1119`, Edit layout: "The drag handle and resize handles are not shown otherwise." This is consistent. Add that edit mode shows the card surface plus hairline border and the grid guide.
- `DESIGN.md:1076-1086`, Tabs: nothing about hover. Add "an inactive tab washes as a whole on hover; the active tab gets no hover wash".
