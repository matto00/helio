## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `69b83aff203b8643466be05f7dead9de22a08131` against the live-resolved base
`dac1cf6760a16f95ead73d914a59fab989437c9c` (`resolve-review-base.sh`, exit 0).
Evidence root: `/home/matt/Development/helio/.concertino/runs/HEL-2099/evidence/.concertino/scratch/HEL-2099/` (abbreviated `EV/` below).

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY`.
- **AC1, the guard reads the backdrop with hovered ancestors.** In `e2e/support/state-surface-contrast-guard/probe.ts:94`,
  `readBackdrop` now runs inside the forced-state loop. It runs after `settleTransitions` and `readSnapshot`, and before
  `page.mouse.move(0, 0)` resets the pointer.
  - The hover is a real Playwright pointer hover (`probe.ts:70-74`, parent first, then the candidate). A real pointer
    puts every ancestor into `:hover`.
  - `readBackdrop` (`backdrop.ts:18`) walks `getComputedStyle` from `parentElement` upward. During that hover it
    therefore sees the hovered row's repainted background.
  - The pre-loop read was removed. Traced and correct.
- **AC2, red first.**
  - Red commit `a464923af` adds only the fixture spec and planning artifacts. `git diff dac1cf676 a464923af -- e2e/support`
    is empty, so the red run in `red-fixture-run.txt` was taken on the unmodified guard. The red is genuine.
  - The guard fix comes later, in `861a3b047`.
  - The mutation flips only the wash cell. The evaluator's per-result dump (`eval1-fixture-red-mutation-doctype.txt`
    items 3-4) shows fx-wash at FAIL 1.00 when fixed and PASS 1.2187 when mutated. fx-visible passes in both
    (8.28 / 10.10).
  - My reasoning agrees: rgb(30,60,140) clears the threshold against both white and W.
  - I did not re-run Playwright myself (the worktree has no `node_modules`). The pasted outputs are specific and
    unambiguous, and the mechanism checks out by reading the code.
- **AC3, the pages the guard covers.** The evaluator reports 43 passed with every guard spec plus the fixture and
  `unresolvedFraction=0`. The baseline-to-after comparison is in `coverage-comparison.txt`. The three newly failing
  surfaces were fixed in CSS:
  - the connectors base soft hover, with the raised overrides removed
  - pipelines Share, now `--app-surface-soft`
- **Fixed hovers in the running app.** Servers were started via `start-servers.sh` and `assert-phase` printed PASS, at
  1440px, with real pointer hovers:
  - Connectors "Test connection" and the actions trigger. Dark: button rgb(22,21,20) on the hovered row rgb(35,32,25).
    Light: rgb(239,236,230) on rgb(255,255,255). Both have a border-strong ring.
    Screenshots: `EV/skeptic-conn-test-hover-dark.png`, `EV/skeptic/conn-trigger-hover-light.png`.
  - Pipelines Share has the same values. Screenshots: `EV/skeptic/share-hover-dark.png`, `EV/skeptic/share-hover-light.png`.
  - **Design judgment on the dark "darker than the row" hover:** acceptable. It reads as a visible inset well with a
    stronger border. It is the same rung the base `.connectors-page__btn:hover` and `.popover__trigger:hover` use
    everywhere else, so it is consistent with sibling controls rather than a one-off. Light reads as a conventional
    tinted pill. Both themes are clearly visible.
- **File length:** every source file touched is well under 400 lines: probe.ts 173, the fixture spec 54,
  ConnectorsPage.css 338, PipelinesPage.css 183. DESIGN.md (2194) grows by 3 lines, but CONTRIBUTING.md
  "Follow-ups" rule 1 exempts Markdown docs.
- **Surfaces the guard does not sample with the same defect.** I injected a static CSSOM scan into the running app
  (`EV/skeptic/scan.js`). For every element with a `:hover` background rule, it resolves the backdrop through hovered
  ancestors, counting both `X:hover` and `X:hover .child` rules, and flags equality.
  - I validated it first: injecting the pre-fix connectors override made it flag "Test connection".
  - I ran it over /pipelines, /pipelines/:id, /sources, /dashboards, /settings, /home and /connectors in both themes.
  - **One instance of this ticket's exact pattern:** the pipeline spine row menu trigger at the compact spine width.
    I confirmed it with a real pointer at 1000x800, where the `spine-column` container is 240px wide and the 226px
    compact rules apply:
    - `.spine-row:hover .spine-row__menu` paints `--app-surface-raised`
      (`frontend/src/features/pipelines/ui/spine/PipelineSpine.rowMenu.css:215-217`).
    - `.spine-row__menu .popover__trigger:hover` also paints `--app-surface-raised` (`PipelineSpine.rowMenu.css:71-75`).
    - Measured with the trigger `:hover` true: dark trigger rgb(35,32,25) on menu rgb(35,32,25); light rgb(255,255,255)
      on rgb(255,255,255). There is no border or shadow change, so the ratio is 1.00 in both themes.
    - The only change is the icon colour (muted to text).
    - Screenshots: `EV/skeptic/spine-trigger-hover-dark-1000.png` (trigger hovered) and
      `EV/skeptic/spine-row-hover-only-dark-1000.png` (row hovered, trigger not). The two are visually identical
      except for the icon tint.
    - The guard never samples this state. pipeline-detail is probed at 1440 (row 285px, not compact) and at 768/390
      (phone layout). The narrow matrix at 1100 covers only /home and /connectors, and at 1100 the row is 237px, still
      not compact.
  - Two lower-confidence hits are not this pattern. `first-run-templates__chip` on /home and /dashboards hovers to its
    resting `first-run-drop` backdrop: a rest-backdrop equality, the HEL-866 class, with no hovered ancestor involved.
    I did not confirm it with a pointer.
- **Console:** the only error was a `404` on `/api/pipelines/:id/schedule` for a pipeline with no schedule, which is
  expected and pre-existing.
- **Cleanup:** I deleted my throwaway user `07fa4c0a-…` by exact id via `buildUserDeleteSql` (count after: 0) and
  stopped the servers via `stop-servers.sh` (`STOPPED ports=7531,10438`).

### Verdict: REFUTE

The guard change, the red-first proof and the three CSS fixes are sound and visibly correct in both themes. But the PR
leaves a live instance of the defect it exists to eliminate: a control whose hover equals its hovered row.

That instance also contradicts the rule this PR adds to DESIGN.md (§5 note and Appendix A.2): "a button or menu
trigger inside a hovered row … its own hover uses `--app-surface-soft`". The fix is one round on the same code
family, so under CONTRIBUTING.md "Follow-ups" rule 2 it belongs in this PR, not in a follow-up.

### Change Requests

1. **Fix the compact spine row menu trigger hover.** In `frontend/src/features/pipelines/ui/spine/PipelineSpine.rowMenu.css`,
   inside the `@container spine-column (max-width: 226px)` block, the unselected row's trigger must not hover to
   `--app-surface-raised`. Its backdrop there is `.spine-row:hover .spine-row__menu`, which is raised (lines 215-217).
   - Add a compact-scoped rule, for example
     `.spine-row:not(.spine-row--selected):hover .spine-row__menu .popover__trigger:hover { background: var(--app-surface-soft); }`
     inside the `(hover: hover)` gating the file already uses. Soft clears 1.10 on raised: 1.122 dark / 1.179 light,
     per the PR's own A.2 row.
   - Keep the wide-layout rule at lines 71-75 as it is. At non-compact widths the row hovers transparent, so raised on
     the canvas is still correct there.
   - Check that the selected compact row (menu transparent over `--app-accent-dim`) is unaffected.
   - Confirm in the running app at about 1000px (the `spine-column` container must be 226px or narrower) in both
     themes, with a real pointer hovering the trigger.
   - Record the measured trigger and menu colours in the evidence, as was done for the other three surfaces.
   - Optional, non-blocking: add a DESIGN.md note naming this surface.

### Non-blocking notes

- **Guard coverage gap, for orchestrator triage:** no guard cell renders the compact spine layout. pipeline-detail is
  probed only at 1440 and 768/390, and 1100 does not cover pipeline-detail. A narrow cell for pipeline-detail at a width
  where the spine container is 226px or narrower (for example 1000px) would have caught item 1 mechanically. Adding it
  may surface other compact-only states, so it is reasonable as a follow-up rather than in this PR.
- `first-run-templates__chip`: my static scan says its hover equals its resting `first-run-drop` backdrop in both
  themes. This is unconfirmed with a pointer and is a different pattern (no hovered ancestor). It is worth a pointer
  check in a follow-up.
- `cycle2-run.txt` line 3 misattributes the two theme-wait failures to `routes.ts:41`. evaluation-2 found them at
  `state-surface-contrast-guard-narrow.ts:98`. Correct it if the file is kept.
