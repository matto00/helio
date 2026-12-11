## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Scope: slice A only (owner ruling 2026-12-11). The image kind and helio-mcp/proposals are follow-ups, not defects.
Tree: worktree HEAD ae06224dcf3e790674f5d5d90fc20c00d4db4c9e. The planning artifacts are uncommitted files in the change folder.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/custom-dashboard-backgrounds/HEL-2029`.
- **Round-4 CR1 is answered in principle.** design.md D4 picks Option 1:
  - the scrim (82%) guarantees body text;
  - muted, secondary and tone colours are adapted with `pickReadableColor` against the backdrop samples;
  - textures are evaluated at their two extreme pixels and HEL-2030's user grain is left unchanged;
  - at least two light-theme presets and one dark-theme preset must be unscrimmed.
  The round-4 non-blocking notes are folded in: `PublicStoryGridCard` is in the host list, `themeAppearancePalette` gets exported, and the import canvas decode moves into `validateSnapshotPayload`.
- **`pickReadableColor` (`theme/panelReadableTones.ts:67-98`):**
  - It steps toward the black/white extreme that beats the worst backdrop.
  - Bare (not strong), body text at 4.5 or more forces backdrop luminance ≥ ~0.23 in light theme and ≤ ~0.15 in dark. So the step always goes toward the theme text extreme, and D4's "always reaches 4.5" claim holds.
  - `resolveSecondaryMix` caps at 100% (= body text), so secondary text also reaches the floor wherever body text does.
- **Backend sites re-grepped** (`backend/src/main`):
  - `DashboardAppearance(` at `DashboardServiceValidation:136` and `DashboardSnapshotRepository:155`;
  - payloads at `PatchSetUndoInverse:98`, `PatchSetApplyRollback:357` and `DashboardSnapshotRepository:110`;
  - the response at `DashboardProtocol:160`.
  These match D2.
- **`.panel-grid-card` hosts re-grepped:** `PanelCard:210`, `StoryPanelCard:229`, `MobilePanelStack:337,346`, `StoryStackCard:84`, `PublicPanelGrid:123` and `PublicStoryCard:186`. All match D4. The skeletons also carry the class, which is harmless.
- **Flat presets under the D4 backdrop rule** (grid colour at 0.62 over the grid base; script `.concertino/scratch/HEL-2029/skeptic5/flat.mjs`):
  - light theme: all 8 dark presets are SCRIM (body 3.44-4.07) and all 4 light presets are unchanged (muted ≥ 5.80);
  - dark theme: the mirror image (light presets body 2.31-2.38 → SCRIM).
  - So no preset falls in the "adapted only" band. That band is reached only by custom colours and custom gradients.
- **Adaptation wiring vs. the tree (the defect below):**
  - `grep -rn "panel-tone-muted"` finds exactly one consumer: `PanelContent.compact.css:24`.
  - `grep -rn "app-text-muted" --include=*.css features/panels shared/ui` finds 101 direct reads in 43 files. These include the table meta text (`TableRenderer.css:40,53,104`), the sticky header text (`DataGrid.frame.css:177`) and the DataGrid chrome/filter row (`DataGrid.chrome.css:26,95,138,180,188,351`).
  - `resolveChartTheme()` (`utils/chartAppearance.ts:91-120`) reads every token, `text`/`textMuted`/tones included, from `getComputedStyle(document.documentElement)`. A custom property set on the grid root can never reach it.
  - The chart tones and `textMuted` are painted as TEXT: reference-line labels (`referenceMarksOption.ts:101-109`, `color: colour`, which is a tone or `textMuted`).
- **A reachable failing case** (script `skeptic5/mid.mjs`): in light theme, a custom gradient `#9ca3af → #a1a1aa` gives:
  - stop contrast 1.004 (not strong by rule 1);
  - body 9.78 (not strong by rule 2), so no scrim;
  - unadapted muted **3.74**.
  `#8b8b8b → #999999` gives body 8.57 and muted **3.28**. In both cases D4 requires adaptation. As planned, the adapted value is emitted as `--panel-tone-muted` on the grid root, which the table meta, header and chrome text never read.
- **Proof coverage:** task 4.2 tests computed colour VALUES. Task 7.1 asserts the scrim pixel and the presence of panels. Neither measures the rendered muted/tone text of a table or chart on an unscrimmed custom gradient. The gap would therefore pass every planned check.

### Verdict: REFUTE

One narrow, design-level defect: the readability mechanism D4 chose is correct in its arithmetic, but the CARRIER it names does not reach the consumers it lists. The planned proofs would not catch it.

### Change Requests

1. **The adapted subordinate colours must be carried where the listed consumers read them (design.md D4 table and "How the floors are met", D5 header bullet; tasks 4.1, 4.2/7.1).**
   - D4 says `--app-text-muted` is adapted "via `--panel-tone-muted`" and emitted on the grid root, so that "every panel WITHOUT its own colour inherits them". In the tree:
     - `--panel-tone-muted` has one consumer (`PanelContent.compact.css:24`);
     - the table meta (`TableRenderer.css:40,53,104`), sticky header (`DataGrid.frame.css:177`) and DataGrid chrome/filter text (`DataGrid.chrome.css:26,95,138,180,188,351`) all read `--app-text-muted` directly.
   - Required: name the carrier. For example:
     - (a) emit the adapted muted value as `--app-text-muted` itself, scoped to view-mode `.panel-grid-card` elements of a dashboard canvas;
     - or (b) state that each named consumer switches to `var(--panel-tone-muted, var(--app-text-muted))` and list them.
   - State which panels receive it. `resolvePanelReadableTones` emits only values that FAIL the theme token, so a user-coloured panel does NOT reset grid-inherited values today, contrary to D4's "keeps its own resolution, as today". Either scope the carrier to cards without `--panel-surface-override`, or record why inheriting is safe (the step is always toward the theme text extreme, so it only increases contrast on the theme's own surfaces).
   - D5's header says its muted text is "adapted against the header tint composited over the worst sample". If one variable serves body and header, say that the header composites are added to the same sample list (pickReadableColor's backdrop list), and drop "the worst sample", which is undefined.
2. **Charts: say how the adapted values reach ECharts (D4, task 4.1).**
   - `resolveChartTheme()` reads from `document.documentElement` (`chartAppearance.ts:91-92`), so nothing set on the grid root reaches a chart.
   - The deferral "the executor names the read site, and wires it if none exists" is therefore a known-missing wire, not an open question.
   - Specify the mechanism. Either:
     - read the computed style of the chart's own host element (it then inherits the card-scoped values from CR1);
     - or pass the hook's adapted values into `buildChartOption`.
   - Name which tokens are adapted for charts. The tones and `textMuted` paint reference-line label text (`referenceMarksOption.ts:101-109`).
3. **Add a proof that fails on the wiring, not only on the values (tasks 4.2 or 7.1).**
   - In light theme, on an unscrimmed custom gradient where unadapted muted fails (e.g. `#9ca3af → #a1a1aa`: body 9.78, muted 3.74), assert the RENDERED colour of:
     - a table meta/header text node;
     - a chart reference-line label (or the chart option's label colour);
     against the backdrop, at 4.5:1 or more (`CONTRACT_RATIO`).
   - This must fail if the carrier from CR1/CR2 is removed (mutation note per C12).

### Non-blocking notes

- **D5 specificity:** D5 claims the edit/drag/resize rules (`PanelGrid.layout.css:88-114`, specificity 0,3,0 and up) "keep overriding" the card-scoped canvas rules. That holds only if they win on specificity or source order: `[data-dashboard-canvas] [data-dashboard-scrim] .panel-grid-card` is also 0,3,0. Gate the canvas rules on view mode explicitly (e.g. `.panel-grid:not(.panel-grid--editing)`). Task 5.2's edit-mode sample would catch a miss, but cheaper to design it out.
- **Multiple colour layers:** the scrim as the "bottom layer under `--panel-surface-override`" needs both as `background-image` layers (`linear-gradient(c, c)`), because `background-color` is a single value. This is an executor detail.
- **Flat-preset table:** by my numbers, the per-theme table task 4.2 must record is: light → 8 dark presets scrimmed and 4 light unchanged; dark → the mirror. No preset is "adapted only".
