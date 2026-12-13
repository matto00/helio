## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD `bb901d2a1bfa4f62aeed1cec15299299f9105234`. The change directory is untracked: ticket.md, proposal.md,
design.md, tasks.md, specs/dashboard-backgrounds/spec.md and skeptic-design-1.md.

### What I verified (with evidence)

**Round-1 change requests**

- **CR1 (texture analysis): resolved.** D1 now drops the fill layer: the new rule is wash over plain `--app-bg`. That
  makes the "independent of the canvas" argument hold for texture too.
  - The rule I checked is the last rule of `App.dashboardCanvas.css:271-276`.
  - `App.dashboardCanvas.css:95-99` sets `--canvas-fill-layer` to the texture tile on texture canvases only.
  - `--canvas-fill-layer` is otherwise defined only under `:root[data-canvas="dots"|"grain"]` (`App.canvas.css:75-82`).
    It is cleared to `none` under `:root[data-canvas] .app-shell[data-dashboard-canvas]` (`App.canvas.css:93-96`).
  - So on an image canvas the layer resolves to `none`, either because it was cleared or through the `none` fallback.
    Dropping it is a no-op for images.
  - Wording nit: D1 says it is cleared "on every `[data-dashboard-canvas]` host". The clear is scoped to
    `:root[data-canvas]`. The conclusion still holds.
  - The false "plate drops the texture noise" Risks sentence is gone. The new Risks sentence is accurate for the new
    rule.
- **CR2 (texture measurement and decision rule): addressed in intent.**
  - It chooses min/5th-percentile/max-luminance sampling.
  - It picks a fix: drop the tile.
  - It records that texture cells can't be red-first, and that the mutation may not apply. See the new CR below for the
    patch geometry.
- **CR3 (flat colours): resolved.**
  - The spec delta now says "a window colour, gradient, texture or image background".
  - The grid-colour-only case is excluded, with a follow-up measurement planned (D1, task 1.3).
  - I confirmed `resolveDashboardCanvas` (`theme/dashboardCanvas.ts:221-225`) gives `kind: "default"` when there is no
    canvas and `background === "transparent"`.
  - I confirmed `useDashboardCanvasStyle.ts:49` sets the attribute only when the kind is not default.
- **CR4 (default unchanged): resolved in substance.** The concrete values are now written into D2: `background-image`
  `none`, `background-color` equal to the error surface, and the mean within `TINT_ALLOWANCE` of `THEME_BASE`.

**Other checks**

- **Banner DOM.** `PanelList.tsx:199-232` renders `StatusMessage` as a direct child of `section.panel-list` at every
  width. Its children are the icon, the text and the Retry button (`StatusMessage.tsx`). The attribute sits on
  `.app-shell` (`App.tsx:119`), which is an ancestor. So `[data-dashboard-canvas] .panel-list > .status-message--error`
  matches on desktop and phone. Its specificity (0,3,0) beats `.status-message--error` (0,1,0).
- **Flat colour with a grid colour.** On `kind: "color"`, `.panel-list` still paints `gridOverride`
  (`dashboardCanvas.ts:245-249`). The widened rule covers that banner.
- **Existing specs.** No requirement in `openspec/specs/dashboard-backgrounds/spec.md` scopes the error plate to image
  only, so the ADDED requirement contradicts nothing.
- **DESIGN.md.** The edit target for D3 is DESIGN.md:71-76 ("on image canvases only; the two tinted rows ... lay them
  over an opaque `--app-bg`"). It exists as described.
- **The e2e helpers exist** as cited (`e2e/support/hel2029-backgrounds.ts`):
  - `THEME_BASE`, `meanColor`, `contrast`, `parseCssColor` and `MAX_DELTA`;
  - `TINT_ALLOWANCE = 45` and the 4x4 left-padding sample at `hel2083-image-tinted-rows.spec.ts:31,55-60`;
  - the presets in `theme.ts:76`.
- **Banner geometry** (`StatusMessage.css`, `theme.root.css`):
  - 1px border, padding `--space-3`/`--space-4` (12px vertical, 16px horizontal), radius `--app-radius-md` (9px);
  - the icon is the first flex child, 1em = 14px at `--text-sm`;
  - the Retry button is `--control-sm` (28px), so the banner is about 54px tall.
  - The ink-free left padding is therefore about 15px wide, from the border to the icon.

### Verdict: REFUTE

One defect remains. The sampling rule that CR2 asked for cannot be implemented as written, and that rule is the
measurement the texture and "proof by construction" claims depend on.

### Change Requests

1. **Fix the sampling patch geometry in design.md D2 and task 1.2.**
   - **The problem.** D2 asks for "a patch of at least 24x24 px in the banner's left padding (no ink)". The left
     padding is about 15px wide between the 1px border and the 14px icon, and the banner is about 54px tall with
     9px-radius corners. A 24x24 patch there must include icon ink, the error-tinted border, or a clipped corner that
     shows the canvas.
   - **Why it matters.** The design asserts every text colour against the patch's MINIMUM and MAXIMUM luminance pixel.
     If the patch includes ink or border, the minimum pixel is the error colour itself, and the gradient cells fail
     after the fix: error on error is about 1:1. If it includes a corner, the extreme pixel is the canvas. Read
     literally, the spec can never go green. An executor who hits this mid-run will improvise, for example by dropping
     the min/max assertion, which weakens the proof.
   - **The fix.** State an ink-free region that actually fits, and its minimum pixel count. For example, the top
     padding band: y from border+2 to border+10, x from about radius+2 to width−radius−2. That is 8 rows by about
     (width−24) px, several thousand pixels at 1280 and 390. It also lies directly above the text, which matches the
     spec scenario "the banner's pixel under its text". The left-padding column (about x+3..x+14, y+10..y+h−10) can be
     an addition.
   - **Check it in the red run.** On the default cell, the region's min equals its max within a pixel or two.

### Non-blocking notes

- **Default cell: computed error-surface colour.** `--app-error-surface` is `color-mix(in srgb, var(--app-error)
  14%|10%, transparent)` (`theme.colors.css:79,155`). `getComputedStyle(...).getPropertyValue("--app-error-surface")`
  returns that `color-mix()` text, not a resolved colour, so a string compare with `background-color` fails. Resolve it
  through a probe element's `background-color`, or compare against the hard-coded expected rgba. The red run will show
  this either way.
- **D1 wording.** The fill layer is cleared to `none` only under `:root[data-canvas]`. Without a user canvas style it is
  simply undefined and falls back to `none`. Same result.
- **Rate budget and thin margin.** Both round-1 notes have been taken up (task 1.4 records the request count; the Risks
  section names the 4.86:1 margin).
- **Ticket type.** The ticket is a bug, but workflow-state still says `TICKET_TYPE: feature`. Task 1.2's measurement on
  current code serves as the root-cause probe.
