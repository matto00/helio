# Design: custom dashboard backgrounds (HEL-2029 slice A)

## Context

- Verified on main ae06224dc (see `.concertino/runs/HEL-2029/evidence/premise-validation.md` and
  `skeptic-design-1.md`):
  - `DashboardAppearance(background, gridBackground)` is stored as a JSON text column (`DashboardRepository`
    `MappedColumnType`), so a new optional field needs **no migration**. Its formats are `jsonFormat2`
    (`DashboardProtocol`), so a lenient canvas read needs a hand-written format.
  - In the app, the flat colour is painted through `--dashboard-background-override` on `.app-shell` (`App.tsx`,
    `resolveDashboardBackground`, a 0.55 tint blend over the theme app base), and `.panel-list` paints the opaque grid
    colour `--dashboard-grid-background-override` (`PanelList.tsx`, a 0.62 blend over the theme grid base) whenever
    `gridBackground != "transparent"`.
  - The per-USER canvas style (`data-canvas`: plain/dots/tonal/grain, `app/App.canvas.css`, HEL-2030) paints
    `.app-content`. A dashboard colour suppresses it through `[style*="--dashboard-background-override"]`.
  - Scroll fades are already mask-image fades (`features/panels/ui/panelScrollFade.css`); they need no change.
  - Opaque sticky/pinned cells (`TableRenderer.css` x6, `shared/ui/DataGrid.frame.css:213`) paint
    `var(--panel-surface, var(--app-surface))` plus `--canvas-fill-layer`; on a gradient that shows as a band.
  - Edit-mode and dragging/resizing cards paint opaque `--app-surface` (`PanelGrid.layout.css:88-114`).
  - The share viewer (`PublicDashboardViewerPage.tsx`) is mounted OUTSIDE the app shell (`AppRoutes.tsx:104`). Its root
    `.public-dashboard-viewer` is a centred `max-width: 1200px` box that scrolls with the document. Below the `sm`
    breakpoint it renders a list of rows with an opaque `--app-surface` fill. It paints no dashboard appearance, and
    `PublicPanelListResponse` deliberately carries none.
  - Contrast code already exists: `getContrastRatio` and `themeAppearancePalette` (`theme/appearance.ts`),
    `PANEL_TONE_TOKEN_MIRROR` (`theme/panelReadableTones.ts`, with a drift test), and the chart theme `text`/`textMuted`
    (`utils/chartAppearance.ts`).
- Owner rulings: the readability guard is an always-on scrim for a strong gradient (2026-12-09). Slice A only: the
  image kind (B) and helio-mcp/proposals (C) are follow-ups (2026-12-11).

- Owner-accepted side effects (2026-12-11, chat via the driver, recorded with the proceed-to-execution ruling):
  1. existing flat-colour dashboards whose body text fails contrast in one theme now get the scrim (the 8 dark presets
     in light theme, and the reverse in dark theme), D4;
  2. DESIGN.md gets bounded carve-outs for a translucent scrim on strong backgrounds and a backdrop blur on
     sticky/pinned cells, with the D5 performance fallback, D8.
- Design gate: 6 REFUTE rounds; the owner ruled proceed-to-execution (2026-12-11T02:29:52Z) with the round-6 fixes
  applied (phone-stack selector branch, chart tones via `--panel-tone-*`, wiring proof at 390 px with a toned chart
  label). The final-gate skeptic checks them against the code.

## Decisions

### D1. Data model: an optional `canvas` beside today's two colours

`appearance.canvas` (optional; absent = none):

- `{"kind": "gradient", "stops": [hex, hex] | [hex, hex, hex], "direction": "to-bottom" | "to-right" |
  "to-bottom-right" | "to-top-right" | "radial"}`
- `{"kind": "texture", "texture": "grain" | "paper"}`

`hex` is `#rrggbb`, accepted case-insensitively and stored lowercase.

The editor kind is derived, never stored twice:

- `canvas` present: its kind;
- else `background != "transparent"` OR `gridBackground != "transparent"`: flat colour (the editor sets Window and
  Grid colours independently, so a grid-only colour is a reachable stored state and is a flat colour);
- else: app default.

Choosing Default in the editor clears BOTH colours (and the canvas). When `canvas` is present it wins: neither
`background` nor `gridBackground` is painted, and the hook sets `--dashboard-background-override` /
`--dashboard-grid-background-override` for the colour kind only, so `--panel-surface` resolves to `--app-bg` on a
gradient or texture canvas (`PanelGrid.layout.css:65-75`).

Rejected: a `kind` discriminator that also covers default/colour. It would duplicate `background` and allow
contradictory stored states.

**Serialisation.** `canvas` is OMITTED, never `null`, when absent. This holds in `DashboardAppearanceResponse`, the
stored column and export. As a result, `PatchSetTargetFingerprint` fingerprints issued before deploy and journaled
undo snapshots compared by equality (`PatchSetUndoConflictCheck`) still match dashboards with no canvas. A test pins
this.

**Write semantics stay REPLACE** (today's PATCH behaviour): an `appearance` without `canvas` clears it. Every
existing writer is fine with that:

- the web editor (the only dispatcher of `updateDashboardAppearance`) always sends `canvas` when one is chosen;
- helio-mcp `update_dashboard` and refinement patch-sets set a colour, and a colour only shows when no canvas wins
  over it;
- rollback and undo carry `canvas` (D2).

**Validation** (`DashboardServiceValidation`, every write that accepts an appearance, import included). Each of these
is a `400` naming the field:

- an unknown `kind`, `direction` or `texture`;
- a stop count outside 2..3, or a stop that is not hex;
- an unknown key inside `canvas`;
- a gradient field on a texture, or a texture field on a gradient.

Nothing is clamped or coerced. So that the `400` can name the field, the request payload carries `canvas` as a raw
`JsValue` (`Option[JsValue]`) and `DashboardServiceValidation` decodes it with an explicit `Either` decoder; a
strictly typed spray format would fail in the entity unmarshaller with a generic message first. Import decodes the
canvas in `validateSnapshotPayload` (service layer, before any write), and `DashboardSnapshotRepository:155` consumes
the decoded domain value rather than re-parsing raw JSON. A STORED canvas that no longer parses reads as absent (fail closed to colour or
default) and never fails a read.

**Domain.** `DashboardAppearance(background, gridBackground, canvas: Option[DashboardCanvas] = None)`, appended and
defaulted so positional constructions compile. `DashboardCanvas` is a sealed trait (`Gradient`, `Texture`).

### D2. Every path keeps the canvas

**Backend.** Every construction of `DashboardAppearance(`, `DashboardAppearancePayload(` and
`DashboardAppearanceResponse(` in `backend/src/main` is enumerated by grep and handled. Known sites:

- `DashboardServiceValidation.normalizeAppearance`;
- `DashboardProtocol` `fromDomain`;
- `DashboardSnapshotRepository` export (`:110`) and import (`:155`);
- `PatchSetUndoInverse:98` and `PatchSetApplyRollback:357`;
- `PatchSetUndoConflictCheck` (equality);
- `PatchSetTargetFingerprint`;
- `PatchSetPreviewDashboardProjection` (through `validateDashboardUpdateRequest`);
- duplicate.

Rollback and undo must restore a prior canvas exactly; a rollback that drops it is the defect this guards. Each path
gets a backend test that round-trips a gradient and a texture.

**Frontend.** Every `DashboardAppearance` object literal is enumerated and handled: the editor preview
(`onPreviewChange`), cancel/restore, `effectiveDashboardAppearance` and the test factories. No preview or cancel path
may drop `canvas`.

The executor records both tables (site, kept or why not) in `round-trips.md` in the change folder.

### D3. Painting: one resolver, one stylesheet, two hosts

**Resolver.** `frontend/src/theme/dashboardCanvas.ts` is pure and unit-tested. It resolves `(theme, appearance)` to
the paint:

- the gradient CSS, with each stop tinted over the theme app base by the SAME 0.55 blend as the flat colour, written
  as legacy hex `linear-gradient`/`radial-gradient` (default sRGB interpolation, which the model reproduces);
- the texture token;
- the **panel backdrop** colours D4 tests;
- the `scrim` flag (D4).

**Switch.** A `data-dashboard-canvas="color|gradient|texture"` attribute, absent for the default kind, is the one
switch that says "a dashboard background wins over the user canvas". The `[style*="--dashboard-background-override"]`
substring rules in `App.canvas.css` are replaced by `[data-dashboard-canvas]`. Flat colour gets the `color` value
ONLY when `background != "transparent"` (exactly when today's override is set), so its painted result is unchanged:
a grid-only colour keeps the user's canvas texture around `.panel-list`, as today. (The derived editor kind and the
D4 backdrop still treat a grid-only colour as a flat colour.) The scrim flag is a separate attribute
(`data-dashboard-scrim`), set whenever D4 says strong, independent of this one.

**Hook.** `useDashboardCanvasStyle(theme, appearance)` returns the style object and the data attributes. Its
consumers are exactly:

- `App.tsx` (on `.app-shell`, replacing the inline `--dashboard-background-override` build);
- `PanelList.tsx` (grid colour; not painted when a canvas is present);
- `PublicDashboardViewerPage.tsx` (D6).

**App host.** `frontend/src/app/App.dashboardCanvas.css` holds every rule for dashboard canvases:

- `.app-content`'s background-image from `--dashboard-canvas-image`;
- the paper texture token (grain reuses `--canvas-grain`'s SVG);
- the scrim (D4);
- the pinned-fill tokens (D5).

The gradient spans the visible area of the `.app-content` scroll container (default attachment, the choice HEL-2030
made for tonal). `background-attachment: fixed` is rejected for the reasons recorded there.

**Share host.** See D6.

### D4. Readability guard: the colours tested, "strong", and the scrim

**The panel backdrop** is the colour or colours a panel's content actually sits on:

- canvas present: the resolved gradient, or the theme app base under the texture;
- else `gridBackground != "transparent"`: the resolved GRID colour (0.62 over the grid base, what `.panel-list`
  paints), whether or not `background` is set;
- else `background != "transparent"`: the resolved dashboard colour (0.55 over the app base);
- else: the theme app base (default kind; the user's own canvas styles are already designed for it).

A unit case covers the grid-only state (`background: "transparent"`, grid colour set) failing the floors.

The pixel model in the proofs uses the same choice.

**Sample points.** The backdrop is evaluated at 11 sample points: the stops plus evenly spaced points along the
gradient line. For `radial`, the points run along the radius. Interpolation is in sRGB channels, so a dip between
stops is caught. A flat colour has one sample point.

**Rendered text colours** (from markdown, table and chart panels). They are all normal-size text, so every one has
the SAME floor: the repo's existing contract `CONTRACT_RATIO` (4.5:1) in `theme/panelReadableTones.ts`, exported and
reused, never restated (DESIGN.md:220 states the same 4.5:1 normal-text floor; today muted text measures 5.43-7.81
on every default-canvas surface, so a lower floor would be a regression):

| Colour | Source | Evaluated against |
| --- | --- | --- |
| `--app-text` (body, cells, markdown) | `themeAppearancePalette[theme].defaultText` | the backdrop sample |
| chart `text` | `chartAppearance.ts` | the backdrop sample |
| `--app-text-muted` (table meta, sticky-header text, chart axis labels) | `PANEL_TONE_TOKEN_MIRROR` | the backdrop sample |
| chart `textMuted` where used as text (axis/meta labels) | `chartAppearance.ts` | the backdrop sample |
| secondary text (`--panel-secondary-text-mix` of `--app-text` toward transparent) | mixed over the backdrop sample | the backdrop sample |
| conditional-format tone text colours | `PANEL_TONE_TOKEN_MIRROR` | the backdrop sample AND each tone-wash backdrop over it, as `resolvePanelReadableTones` does |

The one non-text colour, chart `textMuted` as the "vs" comparison-series line (HEL-1277), is a 2-3 px indicator and
is held to 3:1 (WCAG non-text contrast); it is the only 3:1 floor in this design.

No new token mirror is added. Existing helpers are reused (`getContrastRatio`, `themeAppearancePalette`,
`PANEL_TONE_TOKEN_MIRROR`, `pickReadableColor`, the chart theme); `themeAppearancePalette` and `CONTRACT_RATIO` are
module-private today and get exported. A value missing from them is added to the existing mirror and its drift
test. `panelReadableTones.ts` is 158 lines, so the refactor stays well under the length limit.

**How the floors are met: scrim for body text, adapted colours for the rest (Option 1, skeptic-design-4).** Light
theme has almost no headroom for the subordinate colours: on today's DEFAULT canvas light secondary text is 4.54 and
the weakest tone 4.86 (skeptic-design-4, scripts in `.concertino/scratch/HEL-2029/skeptic4/`). A scrim alone would
have to be ~94% (tones) to ~98.5% (secondary) on a dark stop, i.e. an opaque card. Instead, the repo's existing
mechanism for exactly this problem on a custom panel surface is reused:

- The scrim guarantees BODY text (`--app-text`, chart `text`).
- The subordinate colours are ADAPTED with `pickReadableColor`, exactly as `resolvePanelReadableTones` does for a
  custom panel colour (HEL-1490). Its core is refactored to take a list of backdrop samples (the custom-panel caller
  passes its one surface; its output stays byte-identical). The sample list for a dashboard canvas is: every D4
  sample point as painted (under the scrim when strong), each of those under each tone wash (for tones), and each of
  those under the sticky-header tint (D5, gradient only). One adapted value per colour serves body text and header.
- **Carrier.** The hook ALWAYS emits the adapted values (equal to the theme token when it passes) as
  `--dashboard-text-muted`, `--dashboard-tone-success|warning|error` and `--dashboard-secondary-text-mix` on the
  canvas host, plus `data-dashboard-adapted` whenever the kind is not default. One rule in `App.dashboardCanvas.css`
  re-binds the tokens the consumers ALREADY read, scoped to view-mode cards that have no colour of their own:

  ```css
  [data-dashboard-adapted] .panel-grid:not(.panel-grid--editing)
    .panel-grid-card:not([style*="--panel-surface-override"]),
  [data-dashboard-adapted] .mobile-panel-stack
    .panel-grid-card:not([style*="--panel-surface-override"]) {
    --app-text-muted: var(--dashboard-text-muted);
    --panel-tone-muted: var(--dashboard-text-muted);
    --panel-tone-success: var(--dashboard-tone-success);   /* likewise warning, error */
    --panel-secondary-text-mix: var(--dashboard-secondary-text-mix);
  }
  ```

  (the executor confirms the share grid's root class and adds its equivalent to the same selector list). So every
  direct `--app-text-muted` consumer in a panel (`TableRenderer.css:40,53,104`, `DataGrid.frame.css:177`,
  `DataGrid.chrome.css:26,95,138,180,188,351`) and every `--panel-tone-*` consumer gets the adapted value with no
  per-site edit. A user-coloured panel is excluded by the `:not(...)` (PanelCard writes `--panel-surface-override`
  inline), so it keeps exactly today's own resolution. Edit-mode cards are excluded by `:not(.panel-grid--editing)`
  (they paint opaque `--app-surface`, where the theme tokens already pass).
- **Charts.** `resolveChartTheme()` reads `document.documentElement` (`chartAppearance.ts:91-92`), which the card
  rule cannot reach. It gains an optional host element argument and reads `getComputedStyle(host)`; `ChartPanel`
  passes its own container, which inherits the card-scoped values. With a host it reads `textMuted` from
  `--app-text-muted` (re-bound by the carrier) and the tones `success|warning|error` from
  `--panel-tone-success|warning|error`, falling back to `--app-success|warning|error` (option (a) of
  skeptic-design-6: `--app-*` tones are NOT re-bound, so the table tone washes derived from them are unchanged). These
  feed axis labels and reference-line labels (`referenceMarksOption.ts:25-39,101-109`). Chart `text` is body text and
  is covered by the scrim, not adapted. With no host argument the function reads the root exactly as today. The chart
  option memo (`useChartOption.ts`) gains a dependency on the dashboard's adapted values, so a live editor preview or
  save re-reads them.
- `pickReadableColor` always reaches 4.5:1 here: it steps toward black (light) or white (dark), and at every sample
  where body text already meets 4.5:1 the extreme meets it too (black beats `#211d19`, white beats `#f2efe9`).

**Strong.** A background is strong in theme T when ANY of these holds:

1. stop contrast: the largest contrast ratio between two resolved stops is at least **1.25:1** (gradients only);
2. body legibility: at some sample point, `--app-text` or chart `text` is below 4.5:1 (`CONTRACT_RATIO`).

Rule 2 is evaluated inside `dashboardCanvas.ts` at every sample point, so the "bare" guarantee holds for every input,
not only the enumerated presets. The adapted colours are then computed against the samples AS PAINTED: composited
under the 82% scrim when strong, bare when not. Worst case at 82%: light theme over a black stop, unadapted muted
text already measures 4.59 (skeptic-design-4), so body text is comfortably above 4.5 and the scrim stays translucent
in both themes; the alpha is one value for both themes and D8's "translucent" wording holds.

Consequences, stated so the proof can reach them:

- Light-theme pastel gradients are NOT strong (body text ~14:1 on them, stop contrast < 1.25), so they stay
  unscrimmed and their subordinate colours are adapted. At least two `DASHBOARD_GRADIENT_PRESETS` are pastels that
  are unscrimmed in light theme and at least one is unscrimmed in dark theme; a unit test asserts this, so the spec's
  soft-preset scenario and task 7.1 are reachable in both themes.
- Textures are never strong (body text at the texture's darkest and lightest composited pixel at its declared max
  opacity stays far above 4.5), and their subordinate colours are adapted against those two extreme pixels. HEL-2030's
  user grain (`--canvas-grain`) is NOT changed: the adaptation applies only under `data-dashboard-canvas="texture"`,
  and the dashboard grain reuses the tile unmodified. Paper's max opacity is pinned in the unit test.
- Existing flat colours: the adapted colours apply to them too (one backdrop sample), so a colour that only fails
  the subordinate floors is adapted, not scrimmed; only a body-text failure scrims it.

**Existing flat-colour dashboards may get a scrim or adapted colours (recorded decision).** Rule 2 applies to flat
colours, so existing flat-colour dashboards whose backdrop fails body text are now scrimmed, and those that fail only
subordinate floors get adapted colours. The skeptic's hand calculation found body text failing for the dark presets
in light theme (e.g. Twilight about 4.2:1) and the light presets in dark theme (e.g. Paper about 3.3:1).

This visible change goes beyond the literal "strong gradient" ruling. It is justified by the AC "readable on every
preset in both themes". The executor computes the exact list per theme in task 4.2 (scrimmed / adapted / unchanged)
and records it in a table here, below this paragraph, before the final gate.

**Scrim target.** When strong, `data-dashboard-scrim` is set by the hook, and the scrim paints
`color-mix(in srgb, var(--app-bg) 82%, transparent)` inside the panel radius. Its selector is exactly
`[data-dashboard-scrim] .panel-grid:not(.panel-grid--editing) .panel-grid-card:not(.panel-grid-card .panel-grid-card),
[data-dashboard-scrim] .mobile-panel-stack .panel-grid-card:not(.panel-grid-card .panel-grid-card)` (drag/resize
classes excluded as in D5). It goes on exactly these elements, in view mode only (edit and drag cards are already
opaque `--app-surface`, so nothing is asserted there):

- `.panel-grid-card`, ONE rule, on the element's own background (never a pseudo-element). This one selector already
  reaches every host: the desktop RGL grid cards, the `MobilePanelStack` panel items (`MobilePanelStack.tsx:337,346`),
  the mobile story entry (`StoryStackCard` renders `panel-grid-card story-card story-card--stack` plus the
  `mobile-panel-stack__item` class on the SAME element, `StoryStackCard.tsx:84`, `MobilePanelStack.tsx:168-174`), the
  desktop `StoryPanelCard` (`:229`), the share grid's cards (`PublicPanelGrid.tsx:123`) and the share grid's story
  card (`PublicStoryGridCard`, `PublicStoryCard.tsx:186`). No separate rule is
  written for `.mobile-panel-stack__item`.

It does NOT go on:

- the share list rows (already opaque `--app-surface`);
- dividers;
- nested content. Story members are `.story-card__member`, not `.panel-grid-card`, so they get no layer and no extra
  selector is needed; a `.panel-grid-card` nested inside another (a group member, if HEL-2028 markup nests one) is
  excluded by `.panel-grid-card .panel-grid-card`. Exactly one 82% layer exists per panel, as the pixel model assumes.

Layer order: the scrim is the BOTTOM layer of the card's background. A user panel colour (`--panel-surface-override`)
layers over it, and that panel's readability is then governed by its own colour, as today.

Text outside panels is NOT scrimmed: the dashboard meta row, the empty state, the chips. This is consistent with the
ruling ("behind panel content"); those sit on app chrome tokens, and the e2e test does not assert them.

**Proof.**

- Unit: for every gradient preset, every flat preset, both textures and adversarial custom stops (black, white,
  pure hues, red-to-green), in both themes, every rendered text colour AFTER adaptation meets its floor at every
  sample point (tones also against their wash backdrops), under the scrim when strong, bare when not; the custom-panel
  caller of the refactored resolver produces byte-identical output to today (regression). If 82% does not meet the
  body floor for some input, the scrim alpha is raised (never a floor lowered) and the value recorded here.
- Wiring (e2e, light theme, an unscrimmed custom gradient `#9ca3af -> #a1a1aa`, where unadapted muted measures
  3.74, success 3.72 and body 9.78), at 1280 px (desktop grid) AND 390 px (phone stack): the RENDERED computed colour
  of a table meta text node, a sticky-header text node (1280), a chart muted reference-line label and a chart
  `success`-toned reference-line label (read from the chart's option/instance) each meet 4.5:1 against the sampled
  backdrop. Mutation notes (C12): removing the carrier rule, its phone-stack branch, the chart host argument, or the
  chart tone read each turns it red.
- Running app (e2e): markdown, table and chart panels on a strong and a soft preset, both themes, 1280 and 390 px.
  The scrim is present exactly when strong. The pixel sampled inside a panel next to its text matches the modelled
  composite within 3 levels per channel, using the existing pixel-sampling helper pattern
  (`e2e/support/hel1583-glass-nav/contrast.ts`).

**Per-theme preset table (task 4.2; computed by `resolveDashboardCanvas` on every shipped preset, not copied; pinned by
`dashboardCanvas.test.ts`).** "Scrimmed" = strong, scrim painted; "unchanged" = not strong, the panel keeps the theme
surface and the subordinate colours adapted only where a sample needs it (equal to the theme tokens when they pass).

| Preset set                                         | Light theme | Dark theme |
| -------------------------------------------------- | ----------- | ---------- |
| Flat dark presets (Twilight, Forest, Plum, Ember, Storm, Teal, Rose, Gold) | scrimmed (8) | unchanged (8) |
| Flat light presets (Paper, Mist, Sage, Blush)      | unchanged (4) | scrimmed (4) |
| Gradient pastels (Dawn, Lagoon, Lilac, Meadow)     | unchanged (4) | scrimmed (4) |
| Gradient darks (Dusk, Deep sea, Ember glow, Slate) | scrimmed (4) | unchanged (4) |

No flat preset is "adapted only": a flat preset either fails body text at its single sample (scrimmed) or passes it
(unchanged). The skeptic's prediction (light: 8 scrimmed, 4 unchanged; dark the mirror) held.

### D5. Sticky/pinned fills: two tokens, in one place

An opaque pinned or sticky cell cannot know a gradient colour behind it, and on a scrimmed card its fill must be the
scrim composite, not the bare colour that failed the floors. Every rule below lives in `App.dashboardCanvas.css` and
is scoped to the VIEW-MODE card, never to the host, and gated on view mode explicitly (not on specificity or
source order): every rule has two branches,
`[data-dashboard-canvas=...] .panel-grid:not(.panel-grid--editing) .panel-grid-card` (desktop RGL grid and the share
grid, whose root is also `.panel-grid`, `PublicPanelGrid.tsx:87`) and `[data-dashboard-canvas=...]
.mobile-panel-stack .panel-grid-card` (the phone stack, which renders outside `.panel-grid`, `PanelGrid.tsx:96-115`,
and has no edit mode), with `[data-dashboard-scrim]` where stated. Dragging/resizing states are excluded the same way
(the executor names their classes from `PanelGrid.layout.css:88-114`). The scrim and a user colour are both painted as
`background-image` layers (`linear-gradient(c, c)`), since `background-color` holds one value. Share list rows are not `.panel-grid-card`, so they
never see any of it (D6). Consumed only by panel-hosted grids (page-level tables never sit on a dashboard canvas).

- Scrimmed flat colour: the scrim rule on `.panel-grid-card` sets
  `--panel-surface: var(--panel-surface-override, color-mix(in srgb, var(--app-bg) 82%, <panel backdrop>))`.
  Today's pinned fill, `var(--panel-surface, ...)`, then paints the exact scrim composite with no new token, a
  user-coloured panel keeps its own colour, and edit-mode cards keep theirs. `<panel backdrop>` is the D4 backdrop,
  passed by the hook as `--dashboard-panel-backdrop`. Flat colours that are not scrimmed are unchanged.
- Gradient canvas, on `.panel-grid-card` in view mode:
  - `--canvas-pinned-bg: var(--dashboard-pinned-fill)`, the opaque mean of the gradient as painted (pinned BODY cells
    write `var(--canvas-pinned-bg, <today's fill>)`); see "Measured outcome" below, which replaced the original
    transparent fill plus `blur(24px)` backdrop;
  - `--canvas-header-bg: color-mix(in srgb, var(--app-surface-soft) 55%, var(--dashboard-pinned-fill))`, the opaque
    fill of the sticky HEADER and FILTER-ROW cells (decision (a): they become consumers). Unset elsewhere, so they
    keep today's opaque `--app-surface-soft`. The header's muted text reads `--app-text-muted` as today, which the
    D4 carrier re-binds to the adapted value; the header-tint composites are part of that value's sample list, so
    the 4.5:1 header check is met by adaptation, not by a thicker tint.
  A user-coloured panel (`--panel-surface-override` set) on a gradient opts out: the rule is written
  `:not([style*="--panel-surface-override"])` or equivalent, so its pinned cells keep the panel colour. The executor
  names the exact opt-out selector.

Consumer sites, all named: pinned body cells in `TableRenderer.css` (the 6 tone sites, lines 142-211) and
`DataGrid.frame.css:213`; header cells `DataGrid.frame.css:165-176`; filter-row cells `DataGrid.chrome.css:80-82`.

Why the gradient case works (as shipped):

- A pinned cell paints the opaque mean of the gradient as painted (under the scrim when present), so it sits within the
  recorded band of the gradient colour beside it and matches it exactly on a flat or scrimmed-flat card.
- Content scrolled under a pinned cell or the header is hidden by that opaque fill (the header additionally carries an
  opaque tint over the mean).
- The original design blurred a transparent cell instead; that does not work for a table cell inside the masked scroller
  (see "Measured outcome").

Other kinds:

- Textures keep the position-independent `--canvas-fill-layer` approach (the texture tile becomes the fill layer).
- Flat colours are unchanged unless scrimmed; scrimmed ones use the composite above.

**Required measurement in the running app**, both themes, on a soft gradient, a strong (scrimmed) gradient and a
scrimmed flat preset (Twilight in light, Paper in dark, or whatever task 4.2 records):

- a pinned BODY cell near the bottom, with no content under it, is within 3 levels of the panel surface beside it
  (the canvas, or the scrim composite on a scrimmed card);
- the sticky header: `--app-text-muted` header text meets 4.5:1 (`CONTRACT_RATIO`) against the sampled header fill
  (if the 55% tint does not reach it, the tint is raised, never the floor lowered) at the top and the
  bottom of the viewport on the soft and the strong gradient; no within-3-levels check (its tint is intended);
- a scrolled body row under the header and under a pinned column is not legible (screenshot evidence);
- on the scrimmed flat preset: one pinned-cell sample on a user-coloured panel (matches the panel colour) and one in
  edit mode (matches `--app-surface`), proving the card-scoped rules do not band.

**Performance check:** scrolling a 500-row table with a pinned column on a gradient has no long task over 50 ms in a
Performance trace. If that fails, fall back to an opaque fill of the gradient's mean resolved colour, record the
measured band like HEL-2030's tonal gap, and escalate rather than ship silently.

**Measured outcome (task 5.2, recorded in `mutations.md`): the blur did not work, so the fallback shipped.** A
`backdrop-filter` on a table cell inside the masked table scroller does not blur what scrolls beneath it: rows stayed
legible under the header and the pinned column on every gradient case. The gradient case therefore uses the fallback above
without a performance failure: `--canvas-pinned-bg` is the opaque mean of the gradient as painted (`--dashboard-pinned-fill`,
under the scrim when strong), the `--canvas-pinned-backdrop` token was removed, and `--canvas-header-bg` is an opaque 55% tint of
`--app-surface-soft` over that mean. The recorded band is at most half the gradient's own range between a pinned cell and the
local gradient colour (the e2e tolerance is `max(3, ceil(band / 2) + 1)`: the light soft gradient's band is 8.25, so 6; the dark soft gradient's is 12.65, so 8; measured offsets 3.1-4.2 levels). This is the owner-visible
deviation from the text above.

**Owner ruling (2026-12-11, `escalation.answered`): remove the table scroll-fade mask, then re-measure.** The mask on
`.panel-content--table` (the bottom fade, `PanelContent.layout.css`) is removed (`mask-image: none; animation: none`, pinned by
`PanelContent.tableFade.css.test.ts` and `e2e/hel2029-backgrounds-maskless.spec.ts`). The original design (transparent
pinned fill, `blur(24px)`, translucent header tint, with `--canvas-pinned-backdrop` and the three `backdrop-filter`
declarations restored) was then measured with the mask gone, on the same pinned/scrolled cases (soft and strong
gradient, both themes, 1280 and 390 px; leak threshold 25% of the legible-text spread, about 50 levels):

| case (mask gone, blur restored) | header leak | pinned-column leak | verdict |
| --- | --- | --- | --- |
| soft gradient, light/dark | 54-61 | 156-159 | red |
| strong gradient, light/dark | 49-59 | 145-152 | red |
| scrimmed flat (opaque `--panel-surface`, no blur) | 0-22 | 28-29 | green |

Removing the mask alone does not make a table-cell `backdrop-filter` hide the rows (cycle 1's probe: pinned 159 vs 215
with the mask, header 61 vs 98), so the blur still leaks about three times the threshold on every gradient case. **What
ships, per case:** every gradient case (soft and strong) keeps the opaque mean fill and the opaque header tint above
(measured: header leak 0 at 1280 and 19-24 at 390, pinned leak 28-30, header muted contrast 5.09-7.38:1, pinned cell
within the recorded band); the scrimmed flat case never used the blur and is unchanged; the blur is not shipped
anywhere, so the three `backdrop-filter` declarations and `--canvas-pinned-backdrop` stay removed. The mask removal
ships because it was ruled, even though it did not rescue the blur. The other `mask-image` fades (text, form, markdown,
collection, timeline, home) do not hold sticky or pinned cells and are unchanged, so every surface keeps its fade except
the table, which now has none (its thin scrollbar still marks the region).

HEL-2046 (tonal user canvas) is expected to reuse these tokens.

### D6. Share view: an allow-listed background and its own host

**Wire.** `PublicPanelListResponse` gains `dashboardBackground: {color, gridColor, canvas?}`:

- built field by field from the stored appearance;
- the canvas object is re-serialised from the parsed domain type, never the raw JSON;
- present for every caller of `GET /api/dashboards/:id/panels`;
- no other appearance, owner, layout-version or id field is added.

The schema's `description` (which today says "no appearance") is updated.

**Paint host.** The share viewer is not inside `.app-shell`. A new wrapper element, `.public-dashboard-canvas`,
wraps the existing `.public-dashboard-viewer` box and carries the hook's style and data attributes. Its `::before`
is `position: fixed; inset: 0; z-index: -1` and paints the canvas (gradient image, texture, or colour). The
background therefore spans the whole viewport, not the 1200 px box, and does not scroll with the document. That
matches the app, where the canvas spans the visible area of the scroll container.

This is a fixed pseudo-element, not `background-attachment: fixed`, and it is outside every transformed grid, so the
HEL-2030 objection does not apply. The rules live in `App.dashboardCanvas.css` beside the app host's rules (one file
for every dashboard-canvas rule).

**Grid colour.** For a flat-colour dashboard with `gridColor != "transparent"`, the share grid wrapper paints the
resolved grid colour, as `.panel-list` does in the app. Its panel backdrop is then the grid colour (D4).

**Default.** In the share view the default kind is plain `--app-bg`. The user canvas rules target `.app-content` and
an anonymous viewer has no preference.

**390 px.** The share view renders opaque list rows. The 390 px proof asserts:

- the canvas paints the viewport around and between rows;
- rows keep their opaque `--app-surface`, so no scrim is applied to them and their text contrast is today's;
- no pinned-cell tokens apply to list rows.

**Seam.** A backend seam spec writes `shared-test-fixtures/dashboard-background/*.json` from the real route (flat,
gradient, texture, none). It asserts the exact key set for the owner, share-token and public callers. A frontend test
parses those fixtures through the viewer's own parser, and the fixtures validate against the schema.

### D7. Editor

`DashboardAppearanceEditor.tsx` (354 lines) gains a kind picker: Default / Colour / Gradient / Texture. New UI lives
in new components (`DashboardBackgroundKindPicker.tsx`, `DashboardGradientEditor.tsx`), so no file passes ~400 lines.

- Gradient: presets (`DASHBOARD_GRADIENT_PRESETS` in `theme/theme.ts`, soft by design), 2-3 custom stop colour
  inputs, and a direction select.
- Texture: grain or paper swatches, painted by the same CSS as the canvas (the HEL-2030 swatch pattern).

Shared tokens and components only (DESIGN.md); both themes. As shipped (final gate round 1): the kind picker is the shared
`SegmentedRadioGroup` (`radiogroup` / `radio`, `aria-checked`), and the texture chooser is a radiogroup of tile swatches
(`dashboard-texture-swatch`, following `CanvasStylePicker`) whose tiles are painted by the same `--dashboard-texture-tile`
rules as the canvas, keyed by `data-texture`.

**Phone (390 px): the appearance editor is not reachable, and that is not caused by this change.** The editor is mounted
only by `CommandBar.tsx` and `dashboardMeta/DashboardMetaRow.tsx`, neither of which this PR touches (no diff against
`origin/main`), and the phone's "Dashboard actions" menu offers only Add panel and Refine with AI. So a background cannot be
CHOSEN on a phone; one saved on a wider screen is still PAINTED there, and every 390 px readability, scrim, pinned-cell and
share check in `e2e/hel2029-*.spec.ts` measures that. Reaching the editor from the phone's actions menu is a follow-up, not
part of this slice.

### D8. DESIGN.md amendments (binding rules, not just documentation)

The scrim and the pinned backdrop contradict three binding DESIGN.md texts. Each is amended with a bounded carve-out,
in the style of the existing BottomNav one:

1. **Principle 2** ("Surfaces are opaque ... translucency only where the user opts in"). Carve-out: choosing a
   dashboard background is that opt-in. The scrim is translucent only on a dashboard canvas that is strong (D4). Its
   floors are those in D4, verified by rendered pixels.
2. **§3 [mechanical] rule** ("no translucent surfaces or `backdrop-filter` glass ... except BottomNav and the overlay
   scrim"). Add one exception: the panel scrim (strong dashboard canvases only; panel content boxes only; one layer),
   verified by the D4 rendered-pixel checks. (The original second exception, a pinned-cell backdrop blur with a
   translucent header tint, was dropped when the D5 measurement failed; nothing in the shipped code is translucent
   there.)
3. **Flat-panel carve-out** ("anything inside a panel that must hide content scrolling beneath it paints
   `--panel-surface`"). Amended: on a gradient dashboard canvas it uses `--canvas-pinned-bg` and
   `--canvas-header-bg` (opaque) instead; on a scrimmed flat colour `--panel-surface` is the
   scrim composite (card-scoped, D5); on a texture it lays `--canvas-fill-layer`, as today.

DESIGN.md also documents the four background kinds, the strong rule, and the two tokens next to
`--canvas-fill-layer` (HEL-2046 builds on them).

## Risks / Trade-offs

- A pinned fill that is the gradient's mean differs from the local gradient colour by up to half the gradient's range
  (the recorded band, D5). A soft gradient is visibly off by a few levels beside the pinned cell; the owner rules on it.
- A soft gradient's colour varies over the viewport, so panel text contrast varies. Rule 2 at every sample point
  bounds it.
- Under replace semantics, an MCP colour update, or a stale cached client (PWA) saving a colour, clears a canvas set
  elsewhere. This is consistent with the derived kind. The tool docs are slice C's.
- Existing flat-colour dashboards that fail the floors in one theme gain a scrim there (D4, recorded decision).

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script the pre-commit hook invokes is expected to change. If Execution touches
one, this section must be filled in with the five questions before Delivery.
