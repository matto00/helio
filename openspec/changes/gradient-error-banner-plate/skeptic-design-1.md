## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD `bb901d2a1bfa4f62aeed1cec15299299f9105234` with the change directory untracked: ticket.md, proposal.md,
design.md, tasks.md, specs/dashboard-backgrounds/spec.md.

### What I verified (with evidence)

- **Live plate rule.** `frontend/src/app/App.dashboardCanvas.css` (last rule) is
  `[data-dashboard-canvas="image"] .panel-list > .status-message--error { background: wash, var(--canvas-fill-layer, none) 0 0 / var(--canvas-fill-size, auto), var(--app-bg) }`.
  This matches design.md's quote.
- **Attribute values.** `useDashboardCanvasStyle.ts` sets `data-dashboard-canvas` to `paint.kind` whenever it is not
  `default`. `resolveDashboardCanvas` (`theme/dashboardCanvas.ts`) sets `kind = "color"` only when the **window**
  `background` is not transparent. A dashboard with only a grid colour (`background: "transparent"`,
  `gridBackground` set) resolves to `kind: "default"`, so it gets no attribute. Its `.panel-list` still paints that grid
  colour through `gridOverride`. `deriveEditorKind` calls this case `"color"` in the editor.
- **What `--canvas-fill-layer` is on each canvas.** `App.canvas.css:93-96` clears it to `none` on any
  `[data-dashboard-canvas]` host. On a texture canvas, `App.dashboardCanvas.css:95-99` sets it back to
  `var(--dashboard-texture-tile)`. So on a texture canvas the plate **lays the dashboard texture tile**. design.md
  "Risks" says the opposite ("`--canvas-fill-layer` is the app-level dots/grain fill, not the dashboard texture; on a
  texture canvas the plate drops the texture noise"). That statement is false.
- **Token values** (`theme/theme.colors.css`):
  - Dark: `--app-bg #0f0e0d`, `--app-error #f17b67`, wash 14%, `--app-text #f2efe9`.
  - Light: `--app-bg #f4f2ed`, `--app-error #af3325`, wash 10%, `--app-text #211d19`.
- **(b) Retry and icon on the plain plate.** I computed contrast with WCAG luminance
  (`/home/matt/Development/helio/.concertino/scratch/HEL-2103/skeptic-contrast.py`). The icon is lucide `TriangleAlert`,
  which inherits `color: var(--app-error)`. The Retry label is `--app-text` on a transparent background.

  | Theme | Error text and icon on plate | Retry label on plate |
  | ----- | ---------------------------- | -------------------- |
  | Dark  | 5.92:1                       | 13.95:1              |
  | Light | 4.86:1                       | 12.87:1              |

  Everything passes on a plate with no texture. The light-theme error text has only 0.36 of margin.
- **Texture tile under the plate (light theme).** I modelled the darker tile pixels two ways:
  - **The resolver's own extreme model** (`TEXTURE_MAX_OPACITY` toward black, the same model the HEL-2029 body-text
    guard uses): grain 0.10 gives 3.93:1, paper 0.12 gives 3.76:1.
  - **A realistic desaturated-noise estimate** (grey 51-102 at an effective alpha of 0.05-0.08): 4.26 to 4.58:1.

  Today's banner on a texture canvas already sits on wash over tile over `--app-bg`. **On a texture canvas the widened
  selector changes nothing except the tile's offset.** The texture cells therefore cannot be red on current code, and
  the plan cannot fix them if they fail.
- **Flat colours do fail on current code** (this justifies widening to `color`). A 4096-colour sweep of the 0.55 window
  and 0.62 grid tints gave minimum error-text contrast near 1.0:1 in both themes. The worst cases were grid colours,
  e.g. `#eeff00` in dark and `#000022` in light.
- **(d) The presets can be enumerated.** `DASHBOARD_GRADIENT_PRESETS` (8 entries) is in `frontend/src/theme/theme.ts`.
  That file's only import is a type, and e2e specs already import `../frontend/src/theme/contrastFloor`. A spec can
  import the list directly.
- **(c) Red-first and speed.** `e2e/hel2083-image-tinted-rows.spec.ts` already shows the pattern this needs: a
  `page.route` 500 on `GET /api/dashboards/:id/panels`, then `meanColor` over a 4x4 patch in the left padding, compared
  against the computed `color`. On current code the gradient presets are tinted 0.55 over the theme base. A dark preset
  (Dusk) in light theme, or a light preset (Dawn) in dark theme, should put error text well under 4.5. **Red-first is
  achievable for gradients.** Arbitrary 2-3 stop gradients are allowed (the `<input type="color">` stops in
  `DashboardGradientEditor.tsx`), so a black/white "worst gradient" can be authored.
- **DESIGN.md.** The §2 carve-out (lines ~72-75) names the panel-list error plate for image canvases. D3's edit target
  exists.

### Verdict: REFUTE

The gradient and flat-colour design is sound. I accept widening to `[data-dashboard-canvas]`, `color` included,
because flat colours measurably fail. The **texture** half of the AC is not designed:

- The plan's central argument (D1, "proof by construction ... independent of the canvas") is false for texture.
- The Risks section misstates how texture is painted.
- The planned sampling (a 4x4 mean patch) averages the noise away. It cannot show a texture failure, so a green texture
  cell would be evidence by sampling choice, not by measurement.

### Change Requests

1. **Fix the texture analysis in design.md D1 and Risks.** On a texture canvas `--canvas-fill-layer` is the dashboard
   texture tile (`App.dashboardCanvas.css:95-99`), so the plate keeps the tile. Today's banner already paints wash over
   tile over `--app-bg`. Say in D1 that the widened rule is a near no-op for texture, and limit the "independent of the
   canvas" argument to color, gradient and image. Remove the "plate drops the texture noise" sentence.
2. **Define the texture measurement and a decision rule for it** (design.md D2 and tasks 1.2/1.4).
   - Texture cells must be judged against the **darker tile pixels** under or next to the text, not a 4x4 mean. Use
     for example the minimum, or a low percentile, of a patch of at least 24x24 px in the banner's padding. Another
     option is the resolver's `TEXTURE_MAX_OPACITY` extreme model, which is the project's existing standard for text
     over texture. Pick one and state it.
   - Then state what happens if light-theme texture fails. My model gives 3.76-4.58:1 against a 4.86:1 plate. The
     likely fix is a banner rule for texture canvases that drops the tile from the plate (wash over plain `--app-bg`).
     Only `--app-bg` makes the argument "the plain-theme banner, which passes" hold exactly.
   - If texture passes at the darker pixels, record those figures. Note that texture cells cannot be red-first, because
     the change does not alter them. The red-first AC is satisfied by the worst-gradient cell.
3. **Make the spec delta accurate about flat colours.**
   `specs/dashboard-backgrounds/spec.md` says the plate applies "on every custom dashboard background (flat colour,
   ...)". A grid-colour-only dashboard has no `data-dashboard-canvas`, because `kind` is `default` unless the window
   `background` is set. Its banner sits over the grid override, and my sweep gave down to about 1.0:1 there. That case
   falls under the design's own reason for including `color`, but the widened selector does not cover it. Choose one:
   - cover it, e.g. a rule keyed on the `.panel-list` grid override; or
   - reword the requirement to "a window colour, gradient, texture or image background", and record the grid-only case
     in `measurements.md` as a follow-up candidate with its measured figure.

   The default-background AC is unaffected either way.
4. **Make "default unchanged" a concrete assertion.** D2 says the default cell's computed
   `background-color`/`background-image` and painted pixel "equal those captured on current code (record the baseline
   in the red run)". A test cannot compare against an earlier run. Write the expected values into the spec, e.g.
   `background-image: none`, the computed `--app-error-surface` colour, and the pixel within `TINT_ALLOWANCE` of
   `THEME_BASE`. Confirm in the red run that they hold on current code.

### Non-blocking notes

- **Rate budget.** Batching several PATCH+reload cycles per test under one user can exceed the 120 req/60 s per-user
  budget. Each app load fires the dashboards list, preferences, the panel-status poll and other calls (the HEL-2109
  lesson). Bound the reloads per user, e.g. roughly 6 backgrounds per test across theme × width, or count requests in
  the red run and record the figure.
- **Where the gradient pixel is sampled.** For a `to-right` gradient on current code, the left-padding pixel differs
  from the pixel under the text. That is fine for the red result, but the measurements table should note it. After the
  fix the plate is uniform, so it no longer matters.
- **Icon threshold.** The icon is non-text, so 3:1 would be enough. Asserting 4.5:1 is stricter and costs nothing
  (same colour as the text).
- **Margin.** The light-theme plate margin is thin (4.86:1). Any future change to `--app-error-surface` breaks this, so
  the new spec is a useful guard.
- **Ticket type.** The ticket is a bug, but workflow-state says `TICKET_TYPE: feature`. The root cause (a translucent
  wash over an arbitrary canvas) is evident from the CSS. Task 1.2's measurement on current code serves as the probe.
