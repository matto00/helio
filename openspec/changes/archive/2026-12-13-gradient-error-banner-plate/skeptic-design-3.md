## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/gradient-error-banner-contrast/hel-2103`. HEAD is
  `bb901d2a1bfa4f62aeed1cec15299299f9105234`. The change dir is untracked, and no code has been changed yet.
- **Round 2's change request is resolved.** D2 now samples the top padding band: y from top+border+2 to
  top+border+10, x from left+radius+2 to right-radius-2, with border and radius read from computed style. It requires at
  least 1,000 pixels, uses min and max luminance plus the 5th percentile, and runs an ink-free check on the default cell
  (min/max within 3 per channel). The band sits inside the `var(--space-3)` vertical padding
  (`StatusMessage.css:3`), above the text, and avoids the border and corners. That is consistent with the spec
  scenarios "pixel under its text" and "darkest and lightest pixels of its padding".
- **Round 1's change requests are still addressed:**
  - CR1/CR2 (texture): the rule drops the fill layer, so a texture paints wash over plain `--app-bg`.
  - CR3 (grid-only): the requirement now says "window colour, gradient, texture or image". The grid-only case is
    recorded as a measured follow-up.
  - CR4 (concrete default assertions): `background-image: none`, the probe-resolved `--app-error-surface`, and a mean
    within `TINT_ALLOWANCE` of `THEME_BASE`.
  - Round 2's non-blocking note (the `color-mix` string compare) was taken up.
- **D1 claims checked against the code:**
  - The existing rule is at `frontend/src/app/App.dashboardCanvas.css:271-276`, exactly as quoted.
  - `App.canvas.css:92-96` clears `--canvas-fill-layer` to `none` under `:root[data-canvas] [data-dashboard-canvas]`.
    `App.dashboardCanvas.css:95-100` sets it to the texture tile on texture hosts only.
  - So dropping the layer is a no-op for images and removes the tile for texture. This is correct.
- **Attribute semantics checked:**
  - `useDashboardCanvasStyle.ts` sets `data-dashboard-canvas` only when `paint.kind !== "default"`.
  - `resolveDashboardCanvas` (`dashboardCanvas.ts:221-225`) returns `color` only when `background !== "transparent"`.
  - So the default and grid-only dashboards carry no attribute, as D1 states, and the default banner is untouched by
    the widened selector.
- **Scope:**
  - `PanelList.tsx:199-226` renders `StatusMessage` as a direct child of `section.panel-list` at every width. The
    `.panel-list >` scope therefore covers 1280 and 390 px.
  - The share view has no `.panel-list` (`PublicDashboardViewerPage.tsx:189` uses
    `public-dashboard-viewer__panel-list`), so the widened selector cannot leak into it.
- **The proof-by-construction figures, recomputed independently** from the tokens in `theme.colors.css`
  (dark: bg `#0f0e0d`, error `#f17b67` at 14%; light: bg `#f4f2ed`, error `#af3325` at 10%):

  | Theme | Plate     | Error text / icon | Retry label (`--app-text`) |
  | ----- | --------- | ----------------- | -------------------------- |
  | Dark  | 47,29,26  | 5.92:1            | 13.95:1                    |
  | Light | 237,223,217 | 4.86:1          | 12.88:1                    |

  Both plates are within `TINT_ALLOWANCE` (45) of `THEME_BASE`: the deltas are 32 and 25. The plan can go green.
- **Red-first is achievable.** Light theme with error `#af3325` under a 10% wash over a black gradient stop is far
  below 4.5:1. The authored black-to-white gradient will fail on current code.
- **The test approach has a precedent.** `e2e/hel2083-image-tinted-rows.spec.ts:142-176` already forces the panel-list
  GET to 500 with `page.route` and asserts against `.panel-list > .status-message--error`. The new spec has a working
  template, including not using `openBoard`, which waits for panel cards that never render under a 500.
- **The spec delta** adds one new requirement name and does not collide with
  `openspec/specs/dashboard-backgrounds/spec.md`.
- **DESIGN.md §2 carve-out** (lines 61-76) limits the error-state plate to image canvases today. D3 widens only that
  clause. That is the right edit and the right size.
- **AC coverage:**
  - AC1 is covered by tasks 1.2, 3.1 and 3.3, which cover the gradient and texture matrix in both themes at both widths,
    measured from rendered pixels.
  - AC2 is covered by task 1.4 (the worst-gradient cell is red, committed as `.txt`).
  - AC3 is covered by task 3.2 (hel2083 stays green) and by the default cell in D2.
  - No task goes beyond the ticket except the window-colour inclusion. That inclusion is justified as the same defect
    class, at zero cost to the default background.

### Verdict: CONFIRM

### Non-blocking notes

- `tasks.md` opens with an empty `## Standing Constraints` heading. Either fill it in (no `.env` reads, quoted heredocs,
  scratch directory, resource caps) or delete it. An empty heading looks like a placeholder.
- `TINT_ALLOWANCE` is a local `const` in `hel2083-image-tinted-rows.spec.ts:31`, not an export. Per D2's own rule, move
  it to `e2e/support/` rather than copying it.
- The light-theme margin is thin (4.86:1). The new spec is the guard against a later change to `--app-error-surface`,
  so keep its light-theme cells in the default (non-skipped) set.
- `workflow-state.md` still says `TICKET_TYPE: feature` for a bug ticket. Task 1.2's current-code measurement serves as
  the root-cause probe. This was carried over from round 2.
