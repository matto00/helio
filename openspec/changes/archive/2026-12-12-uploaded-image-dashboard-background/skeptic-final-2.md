## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `f08a23ff5fa9bc639a5924f8762064f8aacc9ba2`. The live review base, from `resolve-review-base.sh`, is `33f81cc92214a4693cca272d441a3f33f440f60b` (origin/main), and the diff is 52 files. The round-2 delta (`4a5b64cc6..f08a23ff5`) touches one source file, `frontend/src/app/App.dashboardCanvas.css` (+19 lines). The rest of the delta is `e2e/hel2083-image-tinted-rows.spec.ts`, `DESIGN.md` and the change docs. Nothing changed under `backend/`, `schemas/` or `shared-test-fixtures/` since round 1.

### What I verified (with evidence)

**Round-1 change requests 1 and 2: done, measured from pixels.**
- The rule `[data-dashboard-canvas="image"] .cross-filter-indicator` (CSS:264-269) lays `--app-accent-dim`, then `--canvas-fill-layer`, then `--app-bg`.
- The rule `[data-dashboard-canvas="image"] .panel-list > .status-message--error` (CSS:271-276) does the same with `--app-error-surface`.
- `.app-shell[data-dashboard-canvas] { --canvas-fill-layer: none }` (App.canvas.css) means the middle layer is empty on an image canvas, so the base is opaque `--app-bg`.
- I ran my own probe in a separate Playwright context on port 7515, with the cross-filter markup injected and the real error component under a mocked 500. It covered yellow, a busy multi-colour "photo" image, white and black, in both themes, at 1280 and 390 px:
  - The cross-filter row's backdrop is the same for every image: light `[245,231,218]`, dark `[40,25,14]`. Its text measures 13.8:1 in light and 14.7:1 in dark (round 1 measured 1.00 to 1.37:1).
  - The error row over yellow (round 1's worst case, 1.68:1) now measures message 4.78:1 and Retry 12.68:1 in light, and 5.86:1 and 13.8:1 in dark.
  - Control: on a HEL-2029 gradient the backdrop is the gradient (`[109,98,92]`). The rule is correctly scoped to image canvases only.
  - Probe: `/home/matt/Development/helio/.concertino/scratch/HEL-2083/skeptic-final-2/probe-r2.mjs`. Output: `.../skeptic-final-2/probe-r2-output.txt`. The first 16 rows were printed by an earlier run that stopped on a login redirect at the same iteration both times. A rerun with `SKIP=16` and a relogin path produced the rest. The error case for the non-yellow boards came back "absent" in my probe, because the mock did not take effect after the first board. Black and white for that row are covered by the e2e run below, and the backdrop does not depend on the image because the plate is opaque.

**The `.panel-list >` scoping claim: true.**
- `StatusMessage` (shared/chrome/StatusMessage.tsx) renders only on `failed`.
- In `PanelList.tsx` it is a direct child of `section.panel-list` (line 216). The sidebar's `StatusMessage`s are outside `.panel-list`, and outside `.app-content`.
- `CrossFilterIndicator` is mounted only at `PanelList.tsx:261`.

**The round-trips.md "Re-derived from the children" table: true, checked against the source.**
- I read the `.panel-list` children at `PanelList.tsx:199-290`, the `.app-content` children at `App.tsx:182+`, and the `.public-dashboard-canvas` children at `PublicDashboardViewerPage.tsx:166-222`.
- Opaque surfaces confirmed from the stylesheets:
  - `.error-boundary__card`, `.first-run-drop` and `.onboarding-checklist` paint `--app-surface`.
  - `.panel-list__zoom-widget` paints `--app-surface-strong`.
  - The theme defines all of these as hex.
- The OutputPicker `Modal` really is opaque. It is a `<dialog>` (`Modal.tsx:261`, opened with showModal into the top layer, outside the canvas), and `.ui-modal` paints `background: var(--app-surface-strong)` (`Modal.css:5`).
- One row the table does not name: the share view's phone list rows (`.public-dashboard-viewer__panel-row`). They paint an opaque `--app-surface` (`PublicDashboardViewerPage.css:28`), so nothing is missing.

**Request 3: e2e and mutations.**
- `e2e/hel2083-image-tinted-rows.spec.ts` drives the real cross-filter through a pie click, Inspect and "Filter by...". It drives the real error row through a 500.
- For each row it asserts:
  - the row's pixel is the theme base within 45 levels;
  - every text in the row reaches the 4.5:1 contract ratio against that pixel.
- The pixels logged in my run match round-trips.md: light `[244.9,232.2,219.8]` and `[236.5,222.1,216.8]`, dark `[37.9,24.5,14.2]` and `[46.75,29.25,25.4]`.
- M8 and M9 report the pixel without the rule at 232 to 235 levels from the base. That matches round 1's independent measurement (the image shows through), and it is far past the allowance, so the assertion can fail.
- I did not re-apply M8 or M9 myself, because the skeptic does not modify code.

**Fresh gates (run by me at HEAD).**
- e2e: all `e2e/hel2083-*` and `e2e/hel2029-*`, 2 workers, `DEV_PORT=7515`, lane DB. Result: **127 passed (7.9m), exit 0**. That is round 1's 111 plus the 16 tinted-row cases, at the final CSS.
- Frontend `npm run lint`, `typecheck` and `format:check`: all green.
- Root `eslint` and `prettier --check` on the new e2e files and the docs: green.
- `check:openspec`, `check:e2e-evidence-paths`, `check:e2e-user-cleanup`, `check:e2e-types` and `scripts/check-tokens.mjs`: all clean.
- jest, 3 workers, 15 canvas, editor, public-background and thunk suites (including `App.canvas.test.ts`): **217 passed**.
- Backend: the tree is unchanged since round 1's `4a5b64cc6`. Round 1's 50/50 run over the six HEL-2083 backend specs, and the evaluator's shard runs, still apply to identical code. I did not rerun sbt.

**Driver requirements.**
- **Ownership on every write:** the round-1 enumeration still holds, because no backend change has been made since.
- **What each caller sees:** proven by `DashboardBackgroundSeamSpec`, which checks owner, share token and anonymous callers, plus editor and viewer, against the shared fixture.
- **Share background built field by field:** `PublicDashboardBackground.publicCanvas` builds it, and the seam test pins it.
- **Scrim and readability in the running app:** checked at 1280 and 390 px, both themes, over light and dark images, on all surfaces: the plates spec, the readability spec, the new tinted-rows spec and my probe.
- **File size:** no created or grown file is over 400 lines. The largest are `DashboardAppearanceEditor.tsx` at 369, `App.dashboardCanvas.css` at 276 and the e2e specs at 228 or fewer.

**Visual judgment (screenshots read).**
- `/home/matt/Development/helio/.concertino/runs/HEL-2083/evidence/e2e-evidence/HEL-2083/cross-filter-white-dark-1280.png`: over white in dark theme, the indicator is a dark, accent-tinged bar with a hairline accent border. It reads as the same chrome family as the scrimmed cards beneath it.
- `.../cross-filter-black-light-390.png`: the phone plates (refresh line, chip row band, indicator) read as one consistent stack over black.
- `.../panel-error-black-light-1280.png` and `.../panel-error-white-dark-390.png`: the error banner keeps its error wash and border. Message and Retry are clearly legible, and it matches the toast's tone.
- No hardcoded colour. Only `--app-*` tokens are used, and the fill-layer idiom matches `TableRenderer.css`.

**Gate-defect check:** no report I relied on rests on mtime ordering. All evidence cited is content: logged pixel values, JSON output and screenshots.

**Process disclosure:**
- My jest command carried `2>&1`, a stderr-into-stdout redirect with no pipe and no truncation. The summary line is complete and unambiguous.
- All servers I started are stopped (`STOPPED ports=7515,10422`).

### Verdict: CONFIRM

### Non-blocking notes
- Request 4 (the error banner on the HEL-2029 gradient: 2.12:1 dark, 3.22:1 light, which predates this PR) is out of scope here by the orchestrator's decision. It still needs its follow-up ticket.
- The light-theme error message clears the floor with a small margin (4.78:1 on the plate). It comes from the base theme token, not from this change.
- Carried over: share one upload-error constant between `DashboardImageBackgroundEditor.tsx` and `ImageEditor.tsx`. Also carried over: in `contain` mode, the share-view empty-state plate shows a tab-like strip on a phone.
