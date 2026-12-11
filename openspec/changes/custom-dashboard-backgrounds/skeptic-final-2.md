## Skeptic Report — final gate (round 2, skeptic-final-2.md)

- **Reviewed:** HEAD `0383614aac45d008002bcae30b5ab87f0fac3b03`.
- **Base:** `e7acd522a` (origin/main), resolved live with `resolve-review-base.sh`.
- **No evaluator has seen this HEAD.** evaluation-3 passed at 8ec041d66. Since then, 162c272b2 (the round-1 fixes) and
  the merge 0383614aa landed, so every gate below is my own fresh run.
- **Evidence durability.** Every artifact cited is persisted under
  `/home/matt/Development/helio/.concertino/runs/HEL-2029/evidence/.concertino/scratch/HEL-2029/skeptic-final-2/`. No
  claim here rests on mtime ordering.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/custom-dashboard-backgrounds/HEL-2029`.

**Gates, all run fresh by me at this HEAD:**

| Gate | Result |
| --- | --- |
| `tsc --noEmit` (frontend) | exit 0 |
| `eslint src --max-warnings=0` | exit 0 |
| `format:check`, `check:tokens`, `check:schemas`, `check:e2e-types`, `check:openspec`, `check:e2e-user-cleanup`, `check:e2e-evidence-paths` | all exit 0 |
| jest, 3 workers: 61 suites covering the changed areas (dashboardCanvas, chartAppearance, the editor and texture chooser, publicDashboard, tableFade, panelReadableTones, App, PanelList, ChartPanel, useChartOption, SegmentedRadioGroup, dashboardTexture, IconThumbnail, iconBlocks) | 493 / 493 |
| `nice -n 19 sbt -J-Xmx3g testOnly`, lane DB: ApiRoutesDashboardCanvasSpec, DashboardBackgroundSeamSpec, DashboardCanvasPathsSpec, PublicLayoutAndFormSchemaRoutesSpec, plus HEL-2048's PanelListOutputKindSpec, PanelListUndecodableKindSpec and PanelListStatementCountSpec | `Suites: completed 7`, `Tests: succeeded 46, failed 0` |
| e2e: all eight `e2e/hel2029-*.spec.ts` files, 2 workers, on 7461/10368 (`start-servers.sh`; `assert-phase.sh servers` printed PASS) | **82 passed (6.7 m)** |

- `git status` was clean after every run.

**Merge with HEL-2048.**
- `git show --cc 0383614aa` shows no conflict hunks.
- `PublicPanelListResolver.scala` keeps `outputKind = outputKindOf(panel)` (line 139) and builds
  `PublicPanelListResponse(..., layout, background)` (line 146).
- The schema and both shared fixtures carry `dashboardBackground`.
- The top-level key-set spec (`PublicLayoutAndFormSchemaRoutesSpec:59`) is
  `Set("items", "total", "offset", "limit", "layout", "dashboardBackground")`.
- HEL-2048's item key-set spec (`PanelListOutputKindSpec:70-72`) still asserts `outputKind`.
- All of these pass (see the sbt row above).

**Round-1 CR 1: paper seam.**
- **The fix is in place.**
  - The paper filter now has `x='0' y='0' width='100%25' height='100%25'`.
  - `baseFrequency='0.0125 0.5'` gives 3 and 120 whole periods across 240 px.
  - Dark paper is now 0.07, the same as dark grain (`App.dashboardCanvas.css:48-58`).
- **The threshold can fail.** I copied the seam spec's body and thresholds into a scratch harness and removed the
  filter-region attributes in flight with `page.route`. The rewrite was applied twice in each test.
  - Light: boundary 1.167 against a median of 0.262. **RED.**
  - Dark: boundary 1.375 against a median of 0.109. **RED.**
  - Under the mutation, the two loudest columns are exactly the tile boundaries, x = 1024 and 1264 (origin 304 + 3 or
    4 x 240).
  - The control passed. With the fix in place, no column exceeds 0.34.
- This confirms the executor's root cause, and the e2e seam spec is a real guard.
- Visually, `render-texture-paper-{light,dark}-1280.png` shows no vertical break. Dark paper reads as faint streaks.

**Round-1 CR 2: texture swatches.**
- `DashboardTextureChooser` is a `radiogroup` of tile swatches whose tiles come from the same `--dashboard-texture-tile`
  rules, keyed by `data-texture`.
- My device-scale-2 captures show paper's streaks and a grain tile in both themes, with the accent border and wash on the
  selected swatch (`editor-texture-paper-dark.png`, `editor-texture-grain-light.png`).

**Round-1 CR 3: kind picker.**
- It now uses `SegmentedRadioGroup`, so keyboard and ARIA work: ArrowRight from Color checked Gradient in my run.
- **But the selected state cannot be seen in the popover.** See CR 1 below.

**Round-1 CR 4: "never scrolls".**
- DESIGN.md (lines 482-490) and `PanelContent.layout.css:103-108` now state what is true: no scroll in the layouts the
  app chooses, and scrolling on the user-override path with no fade.
- No "never scroll" claim about the table remains. The one hit, DESIGN.md:771, is unrelated.

**M9 (390 px carrier).** `hel2029-backgrounds-wiring.spec.ts` now asserts that the header's computed `color` equals the
resolved `--dashboard-text-muted` of the host. It passed in my run.

**D7 phone note.** The editor is mounted only by `CommandBar.tsx` and `DashboardMetaRow.tsx`. Neither file changed
against the base (`git diff e7acd522a HEAD` on both is empty), so the gap is pre-existing, as design.md records.

**AC trace.**
- **Each kind is settable and survives a reload:** `hel2029-backgrounds-editor-share` and `-color-kind` e2e, plus the
  backend paths specs.
- **Readable text in markdown, table and chart panels, both themes:** the render, wiring and pinned e2e (both themes, 1280
  and 390) and `dashboardCanvas.test.ts` against `CONTRACT_RATIO`.
- **The share view shows the same background:** the share e2e at 1280 and 390, and `DashboardBackgroundSeamSpec`.
- **Schemas:** `dashboard-appearance.schema.json` and `public-panel-list-response.schema.json` change in the diff.
- **C1 holds:** `CONTRACT_RATIO` is defined once, in `theme/contrastFloor.ts`.

**Visual judgement.**
- I read the fresh `e2e-evidence/HEL-2029` captures: render, share and pinned images, both themes, 1280 and 390.
- I also took my own device-scale-2 captures of the editor popover in both themes.
- **These hold up:**
  - the strong-gradient card scrim in the app and in the share view at 390;
  - the share view's full-viewport canvas at 1280;
  - the texture swatches;
  - the gradient preset chips.
- I did not use the shared MCP browser. All my captures came from a scratch Playwright harness on port 7461.

### Verdict: REFUTE

Round 1's four change requests are fixed, and the seam fix is proven by a failable guard. One narrow defect was
introduced by the CR-3 fix itself.

### Change Requests

1. **The kind picker's selected segment is invisible inside the appearance popover.** This breaks DESIGN.md §3's
   [mechanical] HEL-866 state-rung rule.
   - **The rule:** a selected state on `--app-surface-strong` (modal, popover and menu interiors) uses
     `--app-surface-soft`.
   - **What ships:**
     - `SegmentedRadioGroup` paints its sliding indicator with `--app-surface-raised` (`SegmentedRadioGroup.css:15-18`).
       That is correct on the `--app-bg` backdrop of Settings, where it was designed.
     - The popover is `--app-surface-strong`.
     - `DashboardAppearanceEditor.css:162-172` resizes the control but does not move the indicator to the popover rung.
   - **Measured** (Gradient selected, pointer away, after the slide settled):

     | Theme | Indicator | Popover | Ratio |
     | --- | --- | --- | --- |
     | Light | rgb(255,255,255) | rgb(255,255,255) | 1.00:1 |
     | Dark | rgb(35,32,25) | rgb(38,35,32) | about 1.03:1 |

     - In dark, the indicator is darker than the popover.
     - The only remaining cue is the label colour: #211d19 against #645e56 in light.
     - In the light capture, the control reads as four plain labels in a box with nothing selected.
     - In Settings, the same control's pill is clearly visible.
   - **This is a regression in this round.** Round 1's hand-rolled chips at least showed an accent fill.
   - **Required:**
     - Give the indicator the popover rung, scoped to this use. For example:
       `.dashboard-appearance-editor__kinds .ui-segmented__indicator { background: var(--app-surface-soft); }`
       (or the equivalent the HEL-866 table prescribes).
     - Add a rendered check that would fail today: the indicator against its real backdrop, in both themes. Either add
       the popover's kind picker to the `state-surface-contrast-guard` overlay spec, or add an assertion in the
       hel2029 editor spec.
   - **Evidence:**
     - `.../skeptic-final-2/kinds-light.png` and `kinds-dark.png`;
     - `settings-seg-light.png` and `settings-seg-dark.png`, for comparison;
     - `measurements.md`;
     - harness `skf2-indicator.spec.ts`.

### Non-blocking notes

- **The dark grain swatch is very faint.** The swatch reads as a near-flat dark tile (`editor-texture-paper-dark.png`).
  That matches the canvas itself at 0.07, so it is honest. Consider it when tuning.
- **Share view heading sizes differ** (pre-existing, from round 1). At 1280 px the table panel's title renders larger
  than the note and chart titles (`share-texture-grain-1280.png`). `PublicPanelGrid` is not in this diff; it belongs in
  follow-up triage.
- **The phone appearance editor is unreachable.** design.md D7 records it as pre-existing, and I confirmed that. It is
  a follow-up.
- **No gate defect.** No report I drilled into discloses unsound evidence mtimes, and no conclusion here depends on mtime
  ordering.
