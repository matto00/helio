## Standing Constraints

- [C1] Every text-readability floor (body, muted, secondary, tone, header text) is CONTRACT_RATIO 4.5:1 from theme/panelReadableTones.ts, reused not restated; 3:1 only for the chart comparison-series line (non-text). Raise scrim/tint alpha, never lower a floor.

## 0. Red first (C12)

- [x] 0.1 Write the failing tests for sections 1-6 (backend specs, frontend unit tests, the e2e specs) and run them
      red, full files. Commit the red output as `.txt` under the change folder before any implementation code.
      Include mutation notes: each guard names the line whose removal turns it red.

## 1. Backend model and validation (D1)

- [x] 1.1 `DashboardCanvas` sealed trait (`Gradient`, `Texture`) and `DashboardAppearance.canvas: Option[...] = None`;
      JSON formats (stored column reads an unparseable canvas as absent).
- [x] 1.2 `DashboardAppearancePayload`/`DashboardAppearanceResponse` carry `canvas`; validation in
      `DashboardServiceValidation` (400 naming the field, no clamping, lowercase hex).
- [x] 1.3 Specs: every validation rejection, replace semantics (appearance without canvas clears it), stored-bad
      canvas reads as absent, and `canvas` OMITTED (not null) when absent in the response, the stored column and
      export (pre-deploy fingerprints and undo snapshots still match).

## 2. Backend round-trips (D2)

- [x] 2.1 Grep every `DashboardAppearance(` / `DashboardAppearancePayload(` construction in `backend/src/main`;
      write `round-trips.md` (site, kept/why) in the change folder.
- [x] 2.2 PATCH, duplicate, export, import, patch-set rollback, undo inverse, undo conflict check, fingerprint,
      preview projection keep the canvas; one test per path with a gradient and a texture.

## 3. Schemas and share-view seam (D6)

- [x] 3.1 `schemas/dashboards/dashboard-appearance.schema.json` (`canvas` oneOf, `additionalProperties: false`),
      `update-dashboard-request` follows by `$ref`; `public-panel-list-response.schema.json` gains
      `dashboardBackground`.
- [x] 3.2 `PublicPanelListResponse.dashboardBackground` built field by field; backend seam spec writes
      `shared-test-fixtures/dashboard-background/*.json` from the real route and asserts the exact key set (no owner,
      layout version or other appearance field) for owner, share-token and public callers.
- [x] 3.3 Fixtures validate against the schema; a frontend test parses them through the viewer's parser.

## 4. Frontend painting and readability (D3, D4)

- [x] 4.1 `theme/dashboardCanvas.ts`: resolve paint per theme (0.55 blend per stop), the panel backdrop (D4: grid
      colour when set), 11 sRGB sample points (radius for radial), strong rules 1-2 (stop contrast; body text). Refactor
      `resolvePanelReadableTones`' core to take backdrop samples (custom-panel output byte-identical) and emit the
      adapted values per the D4 carrier (`--dashboard-*` on the host, one card-scoped rule re-binding
      `--app-text-muted`, `--panel-tone-*`, `--panel-secondary-text-mix`); `resolveChartTheme(host?)` reads the
      chart container's computed style. Export `themeAppearancePalette` and `CONTRACT_RATIO`; no new mirror.
- [x] 4.1a Wiring e2e per D4 (light, `#9ca3af -> #a1a1aa`, at 1280 AND 390 px): rendered table meta, sticky-header
      text, a muted and a `success`-toned chart reference-line label >= 4.5:1; mutation notes for the carrier rule,
      its phone-stack branch, the chart host argument and the chart tone read. `resolveChartTheme(host)` reads
      `--panel-tone-*` (fallback `--app-*`); `useChartOption` memo depends on the adapted values.
- [x] 4.2 Unit proof per D4: every gradient preset, every flat preset, both textures (extreme pixels at declared max
      opacity), adversarial custom stops (incl. red-to-green), both themes, every sample point, every text colour
      after adaptation at 4.5:1 (tones also on their washes; scrimmed when strong, bare otherwise); at least two
      light-theme and one dark-theme gradient presets unscrimmed. Record the per-theme flat-preset table (scrimmed /
      adapted / unchanged) in design.md D4.
- [x] 4.3 `useDashboardCanvasStyle`, consumed by exactly `App.tsx`, `PanelList.tsx` and
      `PublicDashboardViewerPage.tsx`; `data-dashboard-canvas="color|gradient|texture"` replaces every
      `[style*="--dashboard-background-override"]` rule in `App.canvas.css` (flat colour paints as before).
- [x] 4.4 `app/App.dashboardCanvas.css`: gradient image, paper token, the scrim on `.panel-grid-card` ONLY (one rule
      on the element's own background; it already reaches mobile stack items and story entries; no rule on
      `.mobile-panel-stack__item`; view mode; bottom layer under `--panel-surface-override`; excluded on a nested
      `.panel-grid-card`), the share host `.public-dashboard-canvas::before` (fixed, inset 0) and the share grid
      colour.
- [x] 4.5 Share viewer wraps its box in `.public-dashboard-canvas` and paints `dashboardBackground` with the hook;
      default = plain `--app-bg`.
- [x] 4.6 Frontend `DashboardAppearance` literals (preview, cancel, `effectiveDashboardAppearance`, factories)
      carry `canvas`; listed in `round-trips.md`.

## 5. Pinned fills (D5)

- [x] 5.1 Card-scoped rules per D5 (scrimmed flat colour: `--panel-surface` = override or scrim composite;
      gradient: `--canvas-pinned-bg`, `--canvas-pinned-backdrop`, `--canvas-header-bg`, with the user-colour opt-out)
      defined only in `App.dashboardCanvas.css` on the view-mode `.panel-grid-card` (both branches: `.panel-grid` and
      `.mobile-panel-stack`), consumed at the
      named D5 sites (`TableRenderer.css` tone sites, `DataGrid.frame.css:213` and `:165-176`,
      `DataGrid.chrome.css:80-82`); textures use the texture tile as `--canvas-fill-layer`.
- [x] 5.2 (DONE; the measurements failed on the blur and the D5 fallback shipped, see design.md D5 outcome and
      mutations.md) Running-app measurement per D5 (both themes; soft gradient, strong gradient, scrimmed flat preset: pinned
      body cell within 3 levels; header muted text >= 4.5:1 (`CONTRACT_RATIO`) top and bottom; scrolled rows illegible) and a 500-row
      Performance trace (no long task over 50 ms). On failure apply the D5 fallback, record it, and escalate.

## 6. Editor (D7)

- [x] 6.1 `DashboardBackgroundKindPicker.tsx`, `DashboardGradientEditor.tsx`, gradient presets in `theme/theme.ts`;
      `DashboardAppearanceEditor.tsx` stays under ~400 lines.
- [x] 6.2 Unit tests for kind derivation (a grid-only colour is a flat colour) and for the PATCH body each kind sends
      (Default clears both colours and the canvas).

## 7. Proof in the running app

- [x] 7.1 (DONE; the editor sets Color, gradient, texture and default through the UI, six e2e files) e2e specs (`e2e/hel2029-*.spec.ts`, split so each file stays fast): set each kind from the editor, reload,
      second browser context; share view paints the same background (viewport-wide, fixed; at 390 px around the
      opaque list rows); scrim present exactly when strong in view mode with the pixel sample within 3 levels of the
      model (no scrim pixel expected on edit-mode cards); markdown, table and chart panels; both themes; 1280 and
      390 px.
- [x] 7.2 Screenshots of every kind in both themes at both widths saved as evidence.

## 8. Docs

- [x] 8.1 DESIGN.md amendments per design.md D8: bounded carve-outs in principle 2, the §3 [mechanical]
      translucency/backdrop-filter rule and the flat-panel carve-out; plus the background kinds, the strong rule and
      the pinned-fill tokens next to `--canvas-fill-layer` (HEL-2046 builds on them).
- [x] 8.2 CLAUDE.md: the `GET /api/dashboards/:id/panels` entry names `dashboardBackground`.

## 9. Gates

- [x] 9.1 Lint, typecheck, format, jest (3 workers), sbt in shards (`nice -n 19 sbt -J-Xmx3g`), affected e2e specs
      (2 workers); merge from main before the final gate; no file this PR creates or grows past ~400 lines.
