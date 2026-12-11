## Skeptic Report — final gate (round 1, skeptic-final-1.md)

- **Reviewed:** HEAD `fb03a20cd675eeec6f2d0f0974d2a8c7c2310e14`.
- **Base:** `0c65851a6` (origin/main), resolved live with `resolve-review-base.sh`.
- **The merge `2d34cd481` is clean.** No combined-diff hunks. It brings only HEL-2035, including V158.
- **Evaluator PASS predates HEAD.** evaluation-3's PASS was given at 8ec041d66. fb03a20cd came after it and changed
  only DESIGN.md and one CSS comment.
- **Evidence durability.** Every artifact cited below is persisted under
  `/home/matt/Development/helio/.concertino/runs/HEL-2029/evidence/`. No claim here rests on mtime ordering.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/custom-dashboard-backgrounds/HEL-2029`.

**Gates, run fresh by me:**

| Gate | Result |
| --- | --- |
| `npm run typecheck` | exit 0 |
| `npm run lint` | exit 0 |
| jest, 3 workers, the 51 suites matching the changed areas (dashboardCanvas, chartAppearance, the editor, the public background, tableFade, panelReadableTones, App, PanelList, ChartPanel, useChartOption) | 433 / 433 |
| `nice -n 19 sbt -J-Xmx3g testOnly` on `ApiRoutesDashboardCanvasSpec`, `DashboardBackgroundSeamSpec`, `DashboardCanvasPathsSpec` and `PublicLayoutAndFormSchemaRoutesSpec` (lane DB) | `Tests: succeeded 38, failed 0` |

- After the sbt run, `git status` was clean, so the seam spec rewrote no fixture.
- **e2e:** I started the servers with `start-servers.sh` and `assert-phase.sh servers` printed PASS. I ran all seven
  `e2e/hel2029-*.spec.ts` files with 2 workers on 7461/10368: **78 passed (4.8 m)**.
- **Wiring log lines from that run:**
  - 1280 px: meta 5.69:1, success label `#115333` 5.30:1.
  - 390 px: meta 5.70:1, success label 5.30:1.

**AC trace.**

- **Every kind is settable and survives a reload.** `hel2029-backgrounds-editor-share.spec.ts` covers gradient, texture
  and default through the UI, reload and the stored appearance. `hel2029-backgrounds-color-kind.spec.ts` covers colour.
  Backend persistence is covered by the 38 specs above, with the paths listed in round-trips.md.
- **Readability.**
  - The render spec covers markdown, table and chart on strong and soft presets, both themes, 1280 and 390.
  - The wiring spec checks the adapted colours.
  - `dashboardCanvas.test.ts` checks every preset and adversarial stops against `CONTRACT_RATIO`.
- **Share view.** The share tests pass at 1280 and 390, and `DashboardBackgroundSeamSpec` covers the wire.
- **Schemas.** `dashboard-appearance.schema.json` and `public-panel-list-response.schema.json` change in the diff.
- **C1 holds.** `CONTRACT_RATIO` comes from `theme/contrastFloor.ts`, and the wiring and render specs import it.

**Round-6 items, checked against the code and with my own mutations.**

- **Method.** I wrote a scratch harness and edited no source file. It rewrites one Vite-served module in flight with
  `page.route`, and every mutated test asserts that the rewrite applied. Its measurement bodies are copies of the
  wiring, render-scrim and pinned specs.
  - Harness: `.../evidence/.concertino/scratch/HEL-2029/skeptic-final-1/skeptic-mutations.spec.ts` and
    `playwright.skeptic.config.ts`.
  - Results: `.../skeptic-final-1/mutation-results.md`.
  - The unmutated control was 5 / 5 green.

1. **The phone-stack branch is present on all three rules** in `App.dashboardCanvas.css`: the carrier (130-142), the
   scrim (150-164, plus the scrimmed-flat `--panel-surface` rule at 169-179) and the pinned fill (191-199).
   - Breaking the carrier's phone branch: **RED at 390 only.**
     - Meta reads 4.493.
     - The success label falls back to `#166d43` and reads 3.706.
     - 1280 stays green.
   - Breaking the scrim's phone branch: **RED**. The card's background-image is `none`.
   - Breaking the pinned fill's phone branch: **RED**.
     - Light: delta 12.71, tolerance 6.
     - Dark: delta 33.63, tolerance 8.
2. **The chart reads its tones from the host.**
   - `resolveChartTheme(host)` reads `--panel-tone-*` off the host, falling back to the root `--app-*`, and reads
     `--app-text-muted` off the host (`chartAppearance.ts:91-128`).
   - `ChartPanel` passes its container only on an adapted canvas.
   - `useChartOption` depends on `DashboardAdaptedContext`.
   - Mutation `resolveChartTheme(host)` → `resolveChartTheme()`: **RED at both widths** (3.702 / 3.706).
   - Mutation that makes the `--panel-tone-${name}` read a missing token: **RED at both widths** (same values).
3. **The 390 px assertion exists and is load-bearing.** `hel2029-backgrounds-wiring.spec.ts` asserts table meta and the
   `success` label at ≥ 4.5 on `#9ca3af -> #a1a1aa` at 390 px. Mutations 1a, 2a and 2b each turn that 390 px assertion
   red.

**D5 outcome.**

- **The code matches the ruling.**
  - `.panel-content--table` sets `mask-image: none; animation: none` (`PanelContent.layout.css:108-111`).
  - The shared text and form rule keeps its fade.
  - Gradients keep the opaque `--dashboard-pinned-fill` mean and the opaque `--canvas-header-bg` tint
    (`App.dashboardCanvas.css:191-199`).
  - No `backdrop-filter` or `--canvas-pinned-backdrop` remains in the diff.
  - M7 and the design.md D5 "Owner ruling" table record the re-measurement. evaluation-3 independently reproduced the
    leak numbers.
- **Nothing else relied on the fade.**
  - `--scroll-fade-*` is consumed only by the masks of the text, form, markdown and collection surfaces.
  - No test other than the new `PanelContent.tableFade.css.test.ts` names the table mask. That test also pins the
    shared rule.
- **The docs do not fully agree with the code.** See CR 4.

**Visual judgement.** I looked at screenshots from the running app:

- the 78-test run's fresh `e2e-evidence/HEL-2029/*.png`: render, share, editor and pinned images, both themes, 1280 and
  390;
- my own captures of the editor with Texture and Gradient selected, both themes, at 1280.

I did not use the shared MCP browser: its only page was on another lane's port (7480), and I did not navigate it.

What holds up:

- **Strong gradients.** Dusk in light and Dawn in dark get a calm, consistent card scrim. It matches the panel radius,
  and the text and chart reference labels read well.
- **Soft gradients** look good unscrimmed.
- **Share view.** At 1280 it paints the same canvas viewport-wide. At 390 it keeps opaque rows over the canvas, as D6
  says.
- **The editor popover** uses the existing preset-chip recipe, and the gradient swatches paint the real gradient.

What does not hold up is in CRs 1-3.

### Verdict: REFUTE

The mechanics are sound and well proven. Every round-6 item is real and each one goes red under mutation.
Three things a reviewer would reject in the running UI, plus one false statement in a binding doc, stop this shipping
as is. Each is narrow.

### Change Requests

1. **Paper texture shows a visible tile seam every 240 px, worst in dark.**
   - Where: the paper tile in `frontend/src/app/App.dashboardCanvas.css:43-46`, painted at `:56-60` and in the share
     `::before` at `:109-112`.
   - Measured: the adjacent-column difference at every tile boundary (x = 543, 783, 1023, 1263 at 1280 px) is
     **2.79 against a median of 0.37 in dark (7.5x)** and **1.38 against 0.37 in light**.
   - Grain shows no such spike.
   - In the crop, the horizontal streaks visibly break along a vertical line.
   - The likely cause is `baseFrequency='0.035 0.5'` on a 240 px tile: 0.035 x 240 = 8.4 is not an integer, so
     `stitchTiles` cannot tile it. This is a hypothesis.
   - Required:
     - make the tile periodic, for example a horizontal frequency that is an integer multiple of 1/240;
     - add a rendered-pixel check that fails on a boundary seam;
     - while there, reconsider paper's dark-theme opacity. It reads as loud brushed metal next to grain, which drops to
       0.07 in dark while paper stays at 0.12. The ticket asks for a "subtle" texture.
   - Evidence: `.../evidence/.concertino/scratch/HEL-2029/skeptic-final-1/paper-seam-measurement.md`,
     `paper-dark-seam-crop-x900-1150.png`, `.../evidence/e2e-evidence/HEL-2029/render-texture-paper-dark-1280.png`.
2. **The texture chooser is text-only, but design.md D7 specifies swatches.**
   - D7 says: "Texture: grain or paper swatches, painted by the same CSS as the canvas (the HEL-2030 swatch pattern)".
   - `DashboardTextureChooser` (`DashboardBackgroundKindPicker.tsx:45-68`) renders two text buttons, "Grain" and
     "Paper", with no preview. Task 6.1 is ticked anyway.
   - The sibling `CanvasStylePicker` (Settings → Canvas) already shows tile swatches.
   - Required: render swatches painted by the dashboard texture tiles, following that pattern. Or record an owner-visible
     reason in design.md for dropping D7's swatches.
   - Evidence: `.../skeptic-final-1/editor-texture-dark-1280.png` and `editor-texture-light-1280.png`.
3. **The kind picker hand-rolls a segmented single-choice control.**
   - Where: `DashboardBackgroundKindPicker` (`:23-43`), and the same for the texture chooser if it stays a 2-way choice.
   - Default / Color / Gradient / Texture is a mutually exclusive mode switch. That is exactly what
     `shared/ui/SegmentedRadioGroup` provides:
     - `role="radiogroup"` with a roving tabindex and arrow keys;
     - the shared sliding indicator.
   - Settings → Appearance already uses it for the parallel Mode, Type style and Density switches.
   - DESIGN.md §6 says "Use these; do not hand-roll equivalents". The hand-rolled version also gives the popover two
     selected treatments: an accent outline with accent-dim fill on the kind chips, and a neutral fill on the preset
     chips (`editor-gradient-preview.png`).
   - Required: use `SegmentedRadioGroup` for the kind picker. The e2e selectors use
     `getByRole("button", {name: "Background kind: ..."})` with `aria-pressed`, so they move to `radio` /
     `aria-checked`.
4. **A false claim in binding docs, added by fb03a20cd after the evaluator's PASS.**
   - The claim:
     - `DESIGN.md` ("Panel scroll hint", the HEL-2029 parenthetical) says "`.panel-content--table` itself never
       scrolls".
     - `PanelContent.layout.css:103-107` says "This scroller never scrolls itself ... so the fade never painted anyway".
   - In-tree code contradicts it:
     - `shared/ui/dataGridConstants.ts:85-96` and `shared/ui/DataGrid.frame.css:136-138` document that
       `.panel-content--table` DOES scroll on the sanctioned user-override path: filters expanded in a short panel, and
       about 10 px at the 159 px minimum.
     - `openspec/specs/panel-content-sizing/spec.md:48` also says it "SHALL scroll vertically".
   - evaluation-3 measured "does not scroll" only for the default layout.
   - Required: reword both places to what is true. The fade was inactive in the layouts the app chooses, and the table
     now has no fade even on the override path, where its thin scrollbar is the cue. Do not state "never".

### Non-blocking notes

- **The wiring meta check discriminates weakly at 390 px.** With the phone carrier branch broken, meta reads 4.493, red
  by 0.007, because the opaque 55% header tint lightens the patch. The success-label reading (3.706) carries the red.
  Consider sampling a body-cell meta or the filter-row text as well.
- **The phone appearance editor is unreachable.** The appearance trigger is not reachable at 390 px: the dashboard
  actions menu offers only Add panel and Refine with AI. That looks pre-existing, but D7 says "the phone sheet at 390
  px", so the claim or the gap should be recorded.
- **Share view heading sizes differ.** At 1280 px, the table panel's title renders larger than the note and chart titles
  (`share-gradient-strong-1280.png`). `PublicPanelGrid` is not in this diff, so this is likely pre-existing. It is worth
  a look in follow-up triage.
- **Process facts.**
  - The `git commit -n` red commit and the one `sed -i` were disclosed.
  - The red run is committed as `red-run-1.txt`.
  - Nothing I measured depends on them.
- **Workspace residue.** My scratch Playwright config wrote its output to `/home/matt/Development/helio/test-results/`
  in the main checkout. I removed the two directories I created there by exact path. `.last-run.json` remains; it is
  gitignored.
