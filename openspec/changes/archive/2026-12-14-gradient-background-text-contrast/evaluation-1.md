## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `9c83e27366fc6db038d6578d1fc1db1072ab485a` against the live-resolved base `bd4fff4198f59098fc67044ff08a6b73b879df09`
(commits e9014e135 red-first, 9c83e2736 fix).

### Phase 1: Spec Review — FAIL

- AC 1 (4.5:1 on the strongest presets, both themes, measured before and after): PASS. measurements.md has the full
  17-cell x 2-theme matrix before and after. My own re-run reproduces the after figures. For example, cross-filter dark on
  worst/meadow/dawn: text 14.90, Clear 6.92, spread 1. Banner grid-colour-only: 4.82 light / 5.88 dark.
- AC 2 (DESIGN.md tokens, matches HEL-2103): PASS. The fix uses one widened selector list with plain `--app-bg` and no
  fill layer, which is the banner's approach. No new colour.
- AC 3 (e2e contrast check, red by mutation): PASS. e9014e135 contains only specs, support, planning and the red `.txt`;
  it has no CSS. The red run failed 12 of 12 tests and no assertion failed on a `default` cell. The four mutations are
  recorded with concrete failure messages. Between the red commit and the fix, the support module grew by 19 lines (the
  "theme base plus tint" assertion added after mutation 3). That makes the red run stricter, not weaker.
- AC 4 (`TINT_ALLOWANCE` moved, one definition): PASS.
- Tasks match the implementation: **FAIL on one point.** design.md D5 says: "record each file's measured runtime and
  per-test request count. If a file exceeds about 100 s locally, split it into two files by theme." Both files are over
  that line: desktop about 148 s (2 m 28 s), phone about 120 s (measurements.md). Neither was split. The executor
  explains that the 60-90 s estimate assumed parallelism inside a file. That does not change the rule: the rule is about
  measured file runtime, and the runtime was measured. The driver brief also says to keep new specs fast and that a new
  spec file is weighted at the median (52 s) until the weights are regenerated. Each file is unlisted and runs 2-3x
  that, so the CI leg it lands on is unbalanced by about 70-100 s per file. This is the plan's own stated decision, and
  it is cheap to fix, so I am filing it as a Change Request and not as a suggestion.
- Scope creep: none. The App.canvas.test.ts exclusion is a direct consequence of D1 (see Phase 2).
- Regressions: the default background is unchanged. The `default` rows match the before figures to the last digit, and
  `expectNoPlate` passes. The guard specs (137) were reported green. I did not re-run them; the CSS outside the HEL-2120
  block is untouched.
- API/schema: N/A.
- Planning artifacts: accurate. The new spec delta matches the behaviour.
- CONSTRAINTS (workflow-state.md): none recorded.

### Phase 2: Code Review — PASS

Gates, run fresh in WORKTREE_PATH:
- `npm run lint`: clean, zero warnings.
- `npm run format:check`: clean.
- `npm test`: root 134 suites / 1377 tests and frontend 1208 suites / 12251 tests, all passed. The
  "failed to run ... ENOENT" line is a test's own logged output, not a failure.
- `npm --prefix frontend run build`: success.
- `npm run typecheck`: clean.
- Both new spec files, run with `--workers=2` on the lane DB: **12 passed (2.2 m)**, 0 x 429. Cross-filter used 86
  requests per user and banner 33. These match measurements.md.

Code findings:
- `App.dashboardCanvas.css`: the selector widening is correct. The refresh-line padding override comes after the plate
  body and lists both selectors, so source order settles the (0,3,0) tie as design D2 says. Mutation 4 is what proves it.
  Comments are updated.
- Executor claim 4 (the `App.canvas.test.ts` EXCLUDED entry): the reason is sound. The only rule in
  `App.dashboardCanvas.css` that matches the audit's `background: var(--app-bg)` regex is the HEL-2120 plate body. The
  cross-filter and banner rules start with `linear-gradient(...)` and do not match. On main that plate carried
  `background-image: var(--canvas-fill-layer, none)` only because it was image-only. The audit's purpose (no flat hole on
  Dots/Grain) does not apply here: the text plates are meant to be holes, and the spec's uniformity assertion
  (mutation 2) enforces that. The entry does not hide a real violation. See the non-blocking note on granularity.
- e2e support/specs: files are 286 / 228 / 108 lines, all under 400. The support module is reused properly
  (`patchStats`, `bannerBand`, `textColors`, cell definitions from `hel2103-banner.ts`). Regions assert their pixel count
  first, and soft assertions give complete failure output.
- No dead code, no `any`. The `!` non-null assertions on `boundingBox()` follow the existing spec idiom.

### Phase 3: UI Review — PASS

Checked in the running app (dev 7552 / backend 10459, lane DB). Before every result I confirmed the shared MCP browser
had no open dialog and was on port 7552. Screenshots are in `/home/matt/Development/helio/.concertino/scratch/HEL-2120/`
(the lane scratch dir, which outlives the worktree):

- Empty state, Slate (the strongest light preset), 1440: dark `eval1-empty-slate-dark-1440.png`, light
  `eval1-empty-slate-light-1440.png`. Mild Lagoon at 768 light: `eval1-empty-lagoon-light-768.png`. Grid-colour-only
  `#ff2d6f`, dark, 1100: `eval1-empty-gridonly-dark-1100.png`. The plate is one `--app-bg` card at the control radius,
  with the hero centred and its proportions kept. It reads like a panel card and matches the image-canvas look.
- Cross-filter, activated through the real pie click, Inspect, then "Filter by day": Slate light
  (`eval1-crossfilter-slate-light-1440.png`) and Lagoon dark (`eval1-crossfilter-lagoon-dark-1440.png`). The accent wash
  sits on an opaque base, and the text and Clear are legible. The Clear button is reachable (an IconButton with an
  accessible name).
- Phone 390: Lagoon dark (`eval1-phone-lagoon-dark-390.png`) and Slate light (`eval1-phone-slate-light-390.png`). The
  refresh line is a slim inset plate. The chip row is a full-bleed plate under the header. The cards do not move. While
  loading, the reserved refresh slot shows as an empty plate pill, which is acceptable.
- Executor claim 3 (sidebar empty states): no visible regression in any flow I could reach. On the dashboard view the
  dashboards list always keeps the active dashboard (filtering to "zzzqqq" still lists "E ACTIVE"), so the sidebar
  "No matches" / "No dashboards yet" states cannot render while `data-dashboard-canvas` is present. Dialog empty states
  (Share dialog "No share links yet", command palette) are portalled outside `.app-shell`. I measured the Share dialog
  case: `inShell: false`, transparent background, its own `64px 32px` padding, so it is unaffected. Image canvases
  already had the same theoretical exposure.
- Console: 0 errors across all flows. There was one pre-existing Redux selector-memoization warning when the Share
  dialog opened. It is unrelated to this CSS.
- Breakpoints checked: 1440, 1100, 768, 390. No layout breakage.
- Whether a mild pastel gradient now looks over-plated is a subjective judgment, so I leave it to the skeptic.

### Overall: FAIL

### Change Requests

1. **Split the two spec files as design.md D5 requires (a file over about 100 s is split).** Measured: desktop about
   148 s, phone about 120 s. Suggested split, which keeps every file near or under the threshold and isolates the costly,
   timing-sensitive interaction:
   - Move the two `cross-filter indicator contrast` tests out of `e2e/hel2120-text-contrast-desktop.spec.ts` into a new
     `e2e/hel2120-text-contrast-crossfilter.spec.ts`, together with `activateCrossFilter` and `makeChartAPie`. That is
     about 60 s. The empty-state and banner tests stay in the desktop file, about 85 s.
   - Split `e2e/hel2120-text-contrast-phone.spec.ts` by theme (light / dark files, about 60 s each). Alternatively,
     record a measured file runtime under about 100 s after any other restructuring.
   - Re-measure each file's runtime alone with `--workers=2` and record it in measurements.md ("Request counts and
     runtimes"). Update the file lists in proposal.md "Impact", design.md D5 and files-modified.md.

### Non-blocking Suggestions

- Executor claim 2 (the flake): `activateCrossFilter` depends on `clickPieChart`'s fixed 1.2 s wait for the ECharts
  entrance animation, and CI runs with `retries: 0`. While moving it (CR1), consider wrapping the click and the dialog
  wait in `expect(async () => { await clickPieChart(card, page); await expect(dialog).toBeVisible({ timeout: 2_000 }); }).toPass()`.
  A missed click then retries instead of failing the leg. If you do not, record it as a candidate flake by title per the
  brief (C11).
- `frontend/src/app/App.canvas.test.ts` EXCLUDED is file-granular, so a future unlayered opaque painter added to
  `App.dashboardCanvas.css` would also pass silently. This matches the granularity of the other entries, but a
  selector-scoped exemption, or an assertion that the file has exactly one such painter, would be tighter.
- measurements.md cites cohesion screenshots in `e2e-evidence/HEL-2120/`. That path is gitignored and disappears with
  the worktree. Persist the ones it relies on (`persist-evidence.sh`) or cite durable refs.
- measurements.md "Not sampled": D5 asked for a sample beside the title's Range box. After the fix the plate is uniform
  (spread 0), so this is moot. One sentence saying so would close it explicitly.
