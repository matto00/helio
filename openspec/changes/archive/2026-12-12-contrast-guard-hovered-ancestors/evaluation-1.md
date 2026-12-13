## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `5f1b63f5013fc2444186c82ec5de3aa0f7f4db1a` (commits a464923af, 861a3b047, 5f1b63f50) against the
live-resolved base `840d58e907c3734102f678c5179d5c87be8eb4c7`. Durable evidence for everything below is in
`/home/matt/Development/helio/.concertino/runs/HEL-2099/evidence/` (`eval1-*`).

### Phase 1: Spec Review — PASS

- AC1: met. `probe.ts:94` reads the backdrop inside the forced-state block, after `settleTransitions` and the state
  snapshot and before the pointer reset. The pre-loop read is removed, so no path can still use the rest read.
- AC2: met, and I reproduced it myself in a detached scratch worktree (removed afterwards):
  - Commit a464923af (fixture spec plus `red-fixture-run.txt`; `probe.ts` unchanged from base) is red at
    `fx-wash` "fail" vs "pass". The red run was committed before the fix, as C12 requires.
  - HEAD is green.
  - A per-result dump on the reverted `probe.ts` (the mutation) gives wash pass 1.2187 (measured against the resting
    white row) and visible pass 10.10. On HEAD: wash fail 1.00, visible pass 8.28. Only the wash flips; the visible
    hover passes before and after.
- AC3: met. The executor's three surfaces are real: I parsed its JSON reporter outputs, and after the fix and before
  the CSS change there were 10 guard failures at ratio=1 on exactly those three surfaces, plus one unrelated
  data-theme wait. All three are fixed. My own run of every guard spec is green, see Phase 2.
- Tasks: all ticked, and they match the work.
- `openspec validate --strict`: valid. Spec delta: accurate.
- Scope: DESIGN.md and the two app stylesheets are in scope (fixes for new guard failures, as AC3 requires).
- CONSTRAINTS in workflow-state.md: empty.

### Phase 2: Code Review — FAIL

Gates I ran myself in WORKTREE_PATH:

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| `npm test` (lane DB) | exit 0: root 133 suites / 1373 tests, frontend 1186 / 12073 |
| `npm --prefix frontend run build` | exit 0 |
| `check:e2e-types` | exit 0 |
| `check:state-contrast:selftest` | 35/0 |
| Guard specs, see below | 43 passed (4.0m), exit 0 |

The guard spec run covered the five `state-surface-contrast-guard-*.spec.ts`, the fixture spec, and
`hel1582-...-state-contrast.spec.ts`, with `HEL_GUARD_LOG_RATIOS=1`, 2 workers, on lane servers 7531/10438 with the
lane DB. Every cell had `unresolvedFraction=0.000`. All three fixed hovers now pass, at 1.1221 dark and 1.1790 light.

The fixture is honest and exercises the real code path. It imports the real `probeView`; it does not use a copy. It
asserts that both cells were probed. The red and green results come from the backdrop read alone.

Executor's constraint breach: it piped one test run through `tail` and redirected JSON reporter output to scratch.
The breach is real and is noted here. The evidence is still sound:
- I reproduced red, green and the mutation independently.
- Its JSON files parse to exactly the counts it reported in `coverage-comparison.txt` (42 to 32 pass with 11
  unexpected, then 43/43).
- My own guard run matches.

Issues:

1. **False "load-bearing" claim in the fixture comment.** `e2e/state-surface-contrast-guard-hovered-ancestor.spec.ts:12-14`
   says the doctype and the 1440x900 viewport are load-bearing, and that without them "the fixture would silently
   exercise nothing". That is not true through the real `probeView`. I ran two variants on HEAD in scratch:
   - No doctype and no `setViewportSize`.
   - A bare `<style>` + `<table>` fragment (no html/head/body) at the default viewport.

   Both gave identical results: wash fail 1.00, visible pass 8.28, test passes. The executor's own probe
   (`d1-hover-chain-probe.txt`) used a hand-written hover sequence, not `probeView`, so its result does not transfer.
   CONTRIBUTING.md ("Comments" / tests: "why a fixture has this particular shape") makes the reason for a fixture's
   shape the one thing worth commenting, so a wrong reason is a defect. A future maintainer would treat both as
   untouchable for no reason.
2. **Redundant hover overrides in `ConnectorsPage.css:309-319`.** With the fix, both scoped overrides now duplicate
   the base rules:
   - `.connectors-page__row-actions .actions-menu__trigger:hover` sets `border-color: var(--app-border-strong);
     background: var(--app-surface-soft)`. That is exactly the shared `.popover__trigger:hover`
     (`frontend/src/shared/chrome/Popover.css:22-25`). The whole block is now dead.
   - `.connectors-page__row-actions .connectors-page__btn--secondary:hover` repeats the base
     `.connectors-page__btn:hover:not(:disabled)` (lines 273-276) for border and background. Only
     `color: var(--app-text)` adds anything.

   These overrides existed (HEL-1805) only to swap soft for raised. Now that they point back at soft, the comment
   above them (lines 301-307) justifies a scope that no longer does anything.

### Phase 3: UI Review — PASS

I did the running-app confirmation the executor could not do. I used my own Chromium on 7531/10438 with the lane
DB, not the shared MCP browser: that browser's only page was on another lane's port (7511), so I did not touch it.
For each surface, theme and breakpoint I seeded a throwaway user, connector, source and pipeline. Both users were
deleted afterwards via `buildUserDeleteSql` by exact id.

- **Hover visibility, all three surfaces (Test connection, connector actions trigger, pipeline Share), both themes.**
  With the real pointer on the control, both the control and its `tr` report `:hover`.
  - Dark: control `rgb(22,21,20)` on hovered row `rgb(35,32,25)` = 1.1221.
  - Light: control `rgb(239,236,230)` on `rgb(255,255,255)` = 1.1790.

  Screenshots of row-hovered vs control-hovered: `eval1-{connector-test-connection,connector-actions-trigger,pipeline-share}-{dark,light}-{row,control}-hover.png`.
  The hover is visibly distinct in each.
- **Breakpoints.** `/connectors` and `/pipelines` at 1440/1100/768/390 in both themes: no horizontal page overflow
  (scrollWidth equals innerWidth), screenshots `eval1-bp-*.png`.
- **Console.** 0 console errors in either theme.
- Unhappy, empty and loading states are unchanged by this diff (it changes only CSS hover colour values).

### Overall: FAIL

### Change Requests

1. `e2e/state-surface-contrast-guard-hovered-ancestor.spec.ts:12-14`: remove the claim that the doctype and the
   1440x900 viewport are load-bearing, because it is false through `probeView` (evidence:
   `eval1-fixture-red-mutation-doctype.txt` item 5). Either delete both and the comment, or keep them with a true
   reason, e.g. "standards-mode document like the app". Also correct the conclusion in
   `.concertino/runs/HEL-2099/evidence/d1-hover-chain-probe.txt`, or add a note that it does not hold for
   `probeView`.
2. `frontend/src/features/connectors/ui/ConnectorsPage.css:301-319`:
   - Delete the `.connectors-page__row-actions .actions-menu__trigger:hover:not(:disabled)` block. It duplicates
     `.popover__trigger:hover`.
   - Reduce the `--secondary` override to only `color: var(--app-text)`, or delete it if the brighter text is not
     wanted.
   - Rewrite the comment to say only what remains true: the row hover is raised, so controls inside the row rely on
     the base soft hover and must not be overridden to raised.
   - Re-run the `/connectors` guard cells (1440/1100/768/390, both themes) to confirm they still pass at
     1.1221/1.1790.

### Non-blocking Suggestions

- `e2e/state-surface-contrast-guard-hovered-ancestor.spec.ts:49`: the comment "Both cells were actually probed (no
  silent skip)" mostly restates the two assertions below it. It is acceptable as intent, but could be cut under the
  CONTRIBUTING test-comment rule.
- In dark theme, `--app-surface-soft` hovers darker than the raised row (22,21,20 on 35,32,25). It is measurably
  visible and token-compliant. Whether "darker on hover" reads right is a visual-design question for the skeptic.
- Constraint reminder: merge main (now at dac1cf676 and later; HEL-2079 may touch picker hovers) before the final
  gate, then re-run the guard specs.
