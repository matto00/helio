## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `6e8edeaeaf025a544f10d64f94f1a68dcc5339e3` (merge of origin/main into the fix). Review base resolved live
with `resolve-review-base.sh` (origin/main): `33ca086cb7a7d7080510400448a3464b86378ab5`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=bug/gradient-error-banner-contrast/hel-2103`.
- **Diff scope** (`git diff 33ca086cb...HEAD --stat`): one CSS rule in `frontend/src/app/App.dashboardCanvas.css`
  (`[data-dashboard-canvas="image"] ...` with the fill layer becomes `[data-dashboard-canvas] .panel-list >
  .status-message--error { background: linear-gradient(wash, wash), var(--app-bg) }`), a DESIGN.md carve-out sentence,
  the new spec and support helper, a one-line `TINT_ALLOWANCE` import move in the HEL-2083 spec, and change artifacts.
  The merge commit 6e8edeaea brings only backend test files from HEL-2101.
- **Default unchanged (code):** `useDashboardCanvasStyle.ts:49` sets `data-dashboard-canvas` only when
  `paint.kind !== "default"`, so the new selector cannot match the default background.
- **Image keeps its plate (code):** `App.dashboardCanvas.css:91-96` clears `--canvas-fill-layer` to `none` under any
  `[data-dashboard-canvas]` and sets it only for texture canvases (`:98-99`). So the old image rule's fill layer was
  always `none`, and the image banner's paint is identical before and after.
- **AC1, 4.5:1 on every gradient and texture, both themes, 1280 and 390 (my own run, lane DB `helio_hel2103`):**
  `npx playwright test e2e/hel2103-gradient-error-banner.spec.ts e2e/hel2083-image-tinted-rows.spec.ts --workers=2`
  printed `28 passed (4.8m)`. The figures were the same at 1280 and 390 px. Every custom-canvas cell (8 presets parsed from
  `theme.ts`, black-to-white, grain, paper, two window colours, the black image) measured text/icon 4.82, Retry 12.76
  in light, and 5.88 / 13.85 in dark. The band spread was 1, at (236,222,216) light and (46,29,25) dark.
- **AC3, the default background (my own run):** text 4.83 light / 5.95 dark, spread 0. The spec also asserts computed
  `background-image: none` and `background-color` equal to the resolved error surface. In the live browser on a fresh
  default dashboard (dark, 390), the computed background was `color(srgb 0.945 0.482 0.404 / 0.14)` with
  `background-image: none`, so the wash is all it paints, as before.
- **AC3, image:** the `image-black` cells passed in the HEL-2103 spec, and all 16 HEL-2083 image tinted-row tests
  passed in the same run.
- **AC2, red first:**
  - `git diff --stat bb901d2a1 bac45fd5e` shows that the red commit touches no `frontend/` file.
  - `git diff bac45fd5e HEAD --stat -- e2e frontend` lists only the CSS file, so the spec was not edited to go green.
  - `red-run.txt` records 12 of 12 tests failing, with the worst gradient at 1.22:1 light. Its control cells (default
    4.83/5.95, image 4.82/5.88) match my green run exactly, which corroborates that it is a real recording.
  - I reproduced the failure in the running app myself. On the worst gradient (light, 1280) I injected the old
    wash-only background. The screenshot shows dark-red text on a grey wash, visibly unreadable:
    `/home/matt/Development/helio/.concertino/runs/HEL-2103/evidence/.concertino/scratch/HEL-2103/skeptic-worst-light-1280-old-emulated.png`.
  - With the fix, the same banner sits on the rose plate:
    `/home/matt/Development/helio/.concertino/runs/HEL-2103/evidence/.concertino/scratch/HEL-2103/skeptic-worst-light-1280-after.png`.
- **Visual judgment (shared MCP browser on port 7535, no dialog, throwaway user):**
  - Dusk gradient, dark, 1280:
    `/home/matt/Development/helio/.concertino/runs/HEL-2103/evidence/.concertino/scratch/HEL-2103/skeptic-dusk-dark-1280-after.png`.
  - Grain texture, dark, 390:
    `/home/matt/Development/helio/.concertino/runs/HEL-2103/evidence/.concertino/scratch/HEL-2103/skeptic-grain-dark-390-after.png`.
    The banner is 366 px wide at a 12 px inset, and `scrollWidth` is 390, so nothing overflows.
  - The banner reads as the same component as on the default board: the same wash, border, radius and Retry control.
    The plate uses only `--app-bg` and `--app-error-surface`, with no hard-coded values. It matches the HEL-2083 sibling
    plates and the DESIGN.md carve-out that names it.
  - The only console errors were the 404s I forced to make the panel list fail.
- **Gates for the changed areas:** `npm run check:e2e-types` produced no errors, and `prettier --check` on the four
  changed source and spec files reported "All matched files use Prettier code style!". The evaluator's
  lint/typecheck/jest/build output is consistent with a CSS-plus-e2e diff, and none of those gates covers a file this
  diff changes in a way my e2e run did not.
- **Cleanup:** I deleted the throwaway user by exact id (`deleteUsersAndFolders`, total 1). `stop-servers.sh` printed
  `STOPPED ports=7535,10442`. The MCP browser is back on `about:blank` with the theme key cleared.

### Verdict: CONFIRM

### Non-blocking notes

- Follow-up candidate: a dashboard with only a grid colour has no `data-dashboard-canvas`, so it keeps the default
  banner over the grid colour. It measured 2.37:1 light and 2.26:1 dark in my run. That background is neither a
  gradient nor a texture, so it is outside this ticket's ACs, and `measurements.md` records it.
- Follow-up candidates from `measurements.md` §"Evidence only": the phone refresh line, the chip row, the empty state
  and the cross-filter indicator all fall below 4.5:1 on the worst gradient.
- `e2e/hel2083-image-tinted-rows.spec.ts` imports `TINT_ALLOWANCE` from `hel2103-banner.ts`, which reads and parses
  `theme.ts` when the module loads. Moving the constant into `hel2029-backgrounds.ts` would decouple the two specs. The
  evaluator raised the same point.
- The meta row reads "0 panels" while the list has failed to load. This is pre-existing and unrelated to this diff.
