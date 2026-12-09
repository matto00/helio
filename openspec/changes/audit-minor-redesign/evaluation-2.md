## Evaluation Report: Cycle 2 (evaluation-2.md)

HEAD reviewed: 4e40e100c0418bbcc4a4bc62448fa9a29b58e0ab. Base: a4e28f65f (origin/main, resolved live).
Cycle-2 commits reviewed: 0ad3a1a3d and 4e40e100c. 4e40e100c supersedes 0ad3a1a3d's end-of-page strip placement.
Owner rulings applied: ticket.md, Owner Rulings, 2026-12-09, (a) and (b). C1 is unchanged and still honoured; no story
files were touched this cycle.

### Phase 1: Spec Review: FAIL

Issues:
- **Cycle-1 CR 1 (spec exception): mostly resolved, one wording defect.**
  - What is right: `specs/home-page/spec.md:4` now says "Above the shelf". It cites the 2026-12-09 ruling, renders no
    placeholder, and keeps 0px for an account with no key numbers. DESIGN.md and `KeyNumbersStrip.tsx` say the same.
    The strip renders above the shelf (`HomePage.tsx:104`), which matches ruling (a).
  - The defect: the new scenario "Arrival moves the page by the strip's height only" (spec.md:18-20) says the shelf and
    timeline "move down by exactly the strip's rendered height (within 1px)". The shipped code moves them by the
    strip's height **plus one row gap**: 111+24 = 135 at 375 and 111+32 = 143 at 1280. I measured this myself, in the
    e2e run and with my own probe. The probe that "pins the ruling" asserts height + gap, so the spec scenario and the
    test that is meant to pin it disagree by 24-32px.
  - My judgment: the movement is within the ruling's intent. The row gap belongs to the strip's own grid row in
    `.home-page`, and no other element changes size or position. The only movement is the strip's footprint
    arriving, once. But a spec that says "exactly the rendered height" while the code and its pin say height + gap is a
    spec divergence. Once archived, it becomes a false statement in `openspec/specs`. See CR 1.
- Task 3.3 is now `[x]` and its text records Tonal as an owner-accepted gap. That matches ruling (b).
- Task 4.6 is still unticked in tasks.md. It is the evaluator's task. The cycle-2 part of `ui-verification.md` covers
  the items still open from cycle 1 (grain and dots screenshots in light and dark, Tonal recorded as accepted). The
  orchestrator may tick it.
- No scope creep, with one small exception: `HomePage.glance.css:24-25` changes the key-numbers grid from
  `auto-fit, minmax(10rem, 1fr)` to `auto-fill, minmax(10rem, 16rem)`. A single number no longer stretches across the
  page. This is a reasonable part of the strip and is non-blocking.

### Phase 2: Code Review: PASS

Gates, run fresh by me at HEAD in WORKTREE_PATH:

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| `npm --prefix frontend run typecheck` | exit 0 |
| `npm --prefix frontend run build` | exit 0 (the executor skipped this) |
| `npm run check:tokens` | exit 0 (the executor skipped this) |
| `npm test` | root 128/128 suites, 1309 tests; frontend 1127/1127 suites, 11617 tests |
| `npm run check:schemas` | in sync |
| `openspec validate audit-minor-redesign --strict` | valid |

`sbt testFull` was not re-run: no backend, schema or fixture file changed since cycle 1 (`git diff 2a5aac082 HEAD --
backend schemas shared-test-fixtures` is empty). It passed in cycle 1.

Cycle-1 change requests, re-checked:

- **CR 2 (probe that can see the strip): resolved.**
  - `e2e/hel2030-home-key-numbers-load.spec.ts`: 8 tests. `seedHome(..., {metric: true})` creates a real two-run
    metric history on a shelf dashboard (`homeLoadProbe.ts:94-131`).
  - The metric tests require exactly two distinct values per series and a step equal to height + gap within 1px.
  - The no-metric tests require zero `.home-keynums` and one value per series.
  - Can it go red? I did not edit the spec, since I never modify code. With my own probe I injected
    `.home-keynums{margin-bottom:20px}` at runtime on a metric account. The step went from 143 to 163, so the spec's
    `|step - expected| <= 1` would fail by 20. A strip that is rendered on the first frame, or that moves twice,
    fails the `toHaveLength(2)` checks. A placeholder fails the no-metric `count === 0` check. The executor's two
    claimed breaks are consistent with this.
- **CR 3 (canvas holes): resolved for Dots and Grain. Tonal is accepted under ruling (b).**
  - `--canvas-fill-layer`/`--canvas-fill-size` are defined for dots and grain only. They are cleared under a dashboard
    background override (`App.canvas.css:62-95`).
  - Every listed painter uses them, including the six tone-coloured pinned-cell rules in `TableRenderer.css`.
  - `App.canvas.test.ts` re-greps every stylesheet. It fails on any `--app-bg`/`--panel-surface` painter that has no
    layer and is not on `EXCLUDED`. Each exclusion carries a reason, and each reason is correct: the rail, landing,
    auth and body base are outside `.app-content`; the picker swatch and edit or drag cards are card surfaces.
  - Live checks: the sticky audit header and the API-token pinned column compute the grain SVG or a 26px dot field,
    in both themes. There are no flat holes; see the `c2-*` screenshots.
- **CR 4 (hel1578-home-changed-dot): resolved.**
  - The `card()` helper is now scoped to `a.home-card`, so `/^Dot A/` no longer also matches `.home-recent__row`.
  - The request budget is stricter than before. An allow-list now covers the shelf reads (panel lists, Outputs,
    history, dashboard-changes), and panel lists are capped at 4 or fewer. The old assertions (one home-summary, no
    `/api/pipelines/<id>/` calls, fewer than 25 calls) are kept.
  - All four tests pass.
- **CR 5 (hel1578-home-page Retry): resolved.**
  - The test still clicks Retry and requires exactly one POST to `/api/pipelines/:id/run` (asserted twice).
  - It then requires "Resolved by a later run" and no Retry or Running button. That text can only appear because the
    run that Retry started succeeded after the seeded failure, so the assertion still tests Retry end to end, and by
    its outcome.
  - The executor's timing explanation is plausible. The transient "Running…" state cannot be asserted reliably
    against a ~100ms static run.
  - The lost transient check is covered at unit level: `NeedsAttention.test.tsx` covers the Running… state.
- **CR 6 (hel1665 side column): resolved.**
  - `sideFirstCard.top` was left unpinned in cycle 1. The side column is now pinned as `recent.top`/`recent.height`
    plus `sideNextCard.top`/`.height`, so the column's position is pinned again.
  - `recent.*` and `sideNextCard.top` were measured on this branch. The base had no feed, so there is no base number
    to use, and the comment says so.
  - The stale comment at `hel1665-home-phone-stability.ts:21` is fixed.
- Code quality: no dead code, no inline FQNs, no magic values without a comment. The new spec file is 87 lines.

### Phase 3: UI Review: PASS (with CR 1's wording carried in Phase 1)

- Full e2e set, no subset: the 18 cycle-1 spec files, plus `hel2030-home-key-numbers-load`, plus
  `hel1678-home-large-font` and `hel1757-web-fonts-local` (both import the touched support file).
  **197 passed, 0 failed, 0 flaky** (20.9 min, throwaway DB, 1 worker). Log: `ui-verification/c2-e2e-run.log`.
- Key numbers load: one move, by height + gap, at 375 and 1280, light and dark. 0px with no key numbers.
- Grain and Dots, light and dark: the sticky audit header and the pinned token column carry the texture, with no
  holes. Screenshots: `ui-verification/c2-audit-sticky-{grain,dots}-1280-{light,dark}.png`,
  `c2-tokens-pinned-dots-390-light.png`, `c2-tokens-pinned-grain-390-dark.png`.
- Tonal: recorded as the accepted known gap (ruling (b)). It is not a defect.
- Console: no errors in the tested flows. The one 401 on `/api/auth/me` came before sign-in.

### Overall: FAIL

### Change Requests
1. `openspec/changes/audit-minor-redesign/specs/home-page/spec.md:20`: the scenario "Arrival moves the page by the
   strip's height only" says "by exactly the strip's rendered height (within 1px)". The code and the pinning spec
   (`e2e/hel2030-home-key-numbers-load.spec.ts:64-70`) move by the strip's height **plus the one `.home-page` row gap**
   (135 = 111+24 at 375, 143 = 111+32 at 1280).
   - Reword the THEN to state what is measured, e.g. "move down by exactly the strip's footprint, its rendered height
     plus the one row gap that comes with it (within 1px), once, and nothing moves after it has settled".
   - Make the same clarification in the requirement sentence at spec.md:4 ("by the strip's own height") and in the
     DESIGN.md Home bullet ("by its own height"), so the three texts agree.
   - No code change. If the orchestrator reads ruling (a)'s "strip's height" as excluding the gap, that is a question
     for the owner, not a code fix. My reading is that the gap is part of the strip's arrival, since nothing else
     moves.

### Non-blocking Suggestions
- On Dots, the header's dot lattice starts at each cell's own origin, so the header row sits a fraction of a cell
  off the canvas grid. It is not a hole; I leave it to the skeptic's visual judgment. `opaque-painters.md` and the
  `App.canvas.css` comment call Dots "position independent ... indistinguishable from the canvas". That is true for
  Grain, but only approximately true for Dots. Soften the wording, or align the lattice with
  `background-attachment`/position if the skeptic flags it.
- When the PR is opened, carry the Tonal known gap and its follow-up, as ruling (b) requires.
