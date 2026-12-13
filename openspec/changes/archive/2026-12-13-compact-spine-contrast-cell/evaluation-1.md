## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `5e8cbbfad205913ff8c5fb1767601bb2c8e4bbbb` (commits 4b0c97b51, 5e8cbbfad) against the live-resolved
base `46ddf154f4ecba1d2628dc8e3ee5536164bf8e95`. Lane constraints file read and obeyed: lane DB `helio_hel2110`
exported in the same command as start-servers.sh, every Playwright run and the cleanup; Playwright at 2 workers, one
batch at a time; no env files opened; servers stopped with stop-servers.sh; tree left clean (`git status` empty).

### Phase 1: Spec Review — PASS
- AC1 (a guard cell for the compact spine at about 1000 px, both themes): met. `NARROW_WIDTHS` gains
  `{ width: 1000, height: 900, routes: ["pipeline-detail"], compactSpine: true }`, run by the new part file
  `e2e/state-surface-contrast-guard-narrow-1000.spec.ts`. The cell asserts the compact layout (`.spine-row__select`
  display `grid`, failure message names the content-box width and `data-live-layout`) and asserts the unselected
  row's menu trigger was stamped and covered. measurements.md records one compact interval, 769..1065 px, with the
  three-column switch at about 1250 px; 1000 px leaves 65 px of margin to the upper edge.
- AC2 (red with the HEL-2099 fix reverted, green): verified independently, see Phase 2. "Green on main" is met as
  "green on the branch as merged". This is stated in the proposal: the cell fails on today's main because of the
  toggle, which design D6 and constraint C1 require this PR to fix.
- AC3 (runtime and shard weights reasonable): verified, see Phase 2.
- All tasks are marked done and match the diff. Scope: the only application change is the D6 toggle hover. HEL-2112
  was not folded in.
- Spec delta: the MODIFIED requirement differs from the live spec only in the intended width/route clause (diffed
  against `openspec/specs/state-surface-contrast-guard/spec.md`). `openspec validate --strict` passes.
- C1 honored: the toggle the cell found is fixed. The cell was not narrowed, excluded or moved.

### Phase 2: Code Review — PASS
Gates, run fresh in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: clean, 0 warnings.
- `npm run format:check`: all files pass.
- `npm run typecheck` and `tsc --noEmit -p e2e`: clean.
- `npm --prefix frontend run build`: built.
- `npm test`: 133/133 root suites (1373 tests) and 1195/1195 frontend suites (12179 tests) passed.

Independent e2e runs (lane ports 7542/10449, lane DB, `--workers=2`):
- Green, unmutated: 2 passed (light 23.4 s, dark 23.8 s, 24.3 s wall). With `HEL_GUARD_LOG_RATIOS=1`, the toggle
  hover measured light 1.119 and dark 1.187. The unselected spine trigger (#12) measured light 1.179 and dark 1.122.
  This matches measurements.md §4. 79 elements were resolved with 0 unresolved, and the trigger was logged as doc id
  28 in both themes.
- Red, HEL-2099 hunk reverted (`git show db6bf22f6 -- …PipelineSpine.rowMenu.css | git apply -R`, uncommitted): 2
  failed. Each theme had exactly one failure, `button "" aria="Step actions for Limit rows" [popover__trigger] (#12)
  (hover) — ratio=1`. Restored with `git checkout --`.
- Red, toggle CSS at main's version (`git checkout 46ddf154f -- LiveOutputColumn.css`, uncommitted): 2 failed. Each
  theme had exactly one failure, `button "Output" [live-output__toggle] (#23) (hover) — ratio=n/a (no … change
  detected at all)`. Restored with `git checkout HEAD --`. The tree was verified clean afterwards.
- I did not re-run the executor's layout-mutation run. Its assertion code was read: it would fail naming the
  content-box width, and the green run proves the assertion passes at 1000 px.

Cost claims verified:
- The `e2e/shard-weights.tsv` median is 48 s (244 rows, 15,745 s total; computed directly).
- `node scripts/e2e-shard.mjs plan` puts `state-surface-contrast-guard-narrow-1000.spec.ts` on leg 4/12 as
  "(defaulted)" 48 s. The 12 legs span 1414–1419 s. This matches measurements.md §5.
- The measured cost of the two cells (about 47 s summed here, about 44.6 s in the executor's run) is close to the 48 s
  default.

File lengths are within the ~400-line limit: `state-surface-contrast-guard-narrow.ts` has 238 lines, the new
`state-surface-contrast-guard-compact-spine.ts` 56, the part spec 13 and `LiveOutputColumn.css` 151.

Code quality:
- The new helper file is cohesive. Its seeding is scoped to the compact cell, so no other view's population changes.
- The compact assertions are keyed on the `compactSpine` flag, not on the width literal (D3).
- The trigger-coverage check mirrors the existing M1 refresh check. The main view is asserted fully sampled, so
  `covered` equals the sampled set there.
- No `any`, no dead imports, no TODOs.
- CSS uses tokens only: `--space-1`, `--space-2`, `--app-radius-sm` and `--app-surface-raised`. The hover is under
  `@media (hover: hover)`, and the focus ring is unchanged.
- The rung `--app-surface-raised` on an `--app-bg` backdrop is the one DESIGN.md A.2 prescribes (1.161 / 1.119). The
  guard's measured ratios confirm it.

### Phase 3: UI Review — PASS
Checked with a scratch Playwright script running its own headless Chromium against the lane dev port 7542. The shared
MCP browser tab was on another lane's port (7538), so I did not navigate it. Two throwaway users were seeded the same
way as the cell (two `limit` steps). Both were deleted afterwards by exact id with `buildUserDeleteSql`; 0 rows
remain.

Label does not move at rest (self-authenticating measurement): in both themes, collapsed and open, at rest and on
hover, the chevron's x is 560. That equals the `.live-output` content-left (560), which is where a zero-padding,
zero-margin button would put it on main. The button box itself starts at 552 (the 8 px padding is cancelled by the
−8 px margin). Height is 22 px and the label y does not change between rest and hover. The type recipe matches the
1440 column eyebrow exactly: 10 px, 1.4 px letter-spacing, uppercase, `--app-text-muted`. The colour is identical per
theme (light rgb(100,94,86), dark rgb(170,164,156)).

Visual judgment (DESIGN.md), both themes:
- At rest, the toggle reads as the same eyebrow as the 1440 column header.
- On hover, a rounded `--app-surface-raised` pill with even 8 px side room appears. In light theme it is a white pill
  on the warm canvas; in dark it is #232019 on the canvas. It is not cropped, and the overhang stays clear of the
  column border.
- The focus-visible ring renders cleanly around the padded box.
- Collapsed and open differ only in the chevron.

Breakpoints: 1440 (column layout, eyebrow), 1100 (disclosure, non-compact), 1000 (compact) and 768 (phone shell, no
toggle) all render without layout breakage.

Console: one generic `Failed to load resource: 404` per page load. This diff (CSS plus e2e only) cannot produce it; it
is pre-existing page behaviour unrelated to this change and is not a finding against it. The toggle has an accessible
name ("Output"), carries `aria-expanded`, and is a native button with keyboard support.

Evidence (persisted):
- /home/matt/Development/helio/.concertino/runs/HEL-2110/evidence/.concertino/scratch/HEL-2110/eval-shots/light-1000-collapsed-rest.png
- …/light-1000-collapsed-hover.png
- …/light-1000-open-hover.png
- …/dark-1000-collapsed-rest.png
- …/dark-1000-collapsed-hover.png
- …/dark-1000-open-hover.png
- …/light-1440-eyebrow.png
- …/dark-1440-eyebrow.png
- …/dark-1000-full.png

The screenshots are illustrative. The load-bearing claims rest on the measured coordinates and guard ratios above,
not on file ordering.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `e2e/support/state-surface-contrast-guard-narrow.ts` header: "2 + 1 + 4 x 2 = 7 width/route pairs" is wrong
  arithmetic. 1100 has 2 pairs, 1000 has 1, 768 has 4 and 390 has 4, so it should be "2 + 1 + 4 + 4 = 11 width/route
  pairs". The "22 cells" figure is correct. The "= 6" in the line before this change was already wrong in the same
  way.
- `LiveOutputColumn.css` `.live-output__toggle:focus-visible` still sets `border-radius: var(--app-radius-sm)`. The
  base rule now sets the same value, so that line can go.
- The trigger-coverage `expect(covered.some(...)).toBe(true)` in the narrow support file has no message. A message
  naming the doc id would match the "fails loudly" intent. The M1 refresh check beside it has the same gap.
