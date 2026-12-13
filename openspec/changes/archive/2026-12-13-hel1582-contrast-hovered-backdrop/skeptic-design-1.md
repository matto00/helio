## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD ff77f6e2798a749117d92318896375f19d2c01e4 (planning artifacts untracked in the change dir).

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` printed READY for this worktree and branch.
- Premise (AC1): in `e2e/hel1582-mobile-pipeline-motion-and-states-state-contrast.spec.ts`, `measureControl` calls the
  inline `readBackdrop` once at line 94, before the `for (state ...)` loop at line 99. Every state composites against
  those resting layers: surface at lines 142-144, classify at 155-156, focus indicator at 169. The design's description
  is accurate. The ticket's blind spot is real here.
- Shared walker: `e2e/support/state-surface-contrast-guard/backdrop.ts:18` `readBackdrop(locator): Promise<{layers:{bg}[], resolved}>`
  flags opacity < 1 and an opaque colour under a background image as unresolved (lines 27-48). The inline copy (spec
  lines 59-72) has neither check and falls back to white (line 96). So D1's claim that the two walkers disagree is true.
  `probe.ts:89-94` reads the backdrop after `settleTransitions` and before `mouse.move(0,0)`, which is what D2 copies.
  `probe.ts:119` gives the unresolved verdict only when the background changed, which is what D3 describes.
- D1 (do not use `probeView`): sound. The spec measures 12 named controls, the pressed state, text 4.5:1, the indicator
  3:1, and the Run pill coverage assertion (lines 249-252). `probeView` covers only hover and focus.
- D5 premise: `PipelineSpine.layout.css:198-202` sets `.spine-row:hover` to `--app-surface-raised`.
  `PipelineSpine.rowMenu.css:46-56` overrides it to `transparent` and gives `.spine-row__select:hover` the
  `--app-surface-raised` fill. Both tokens are opaque (`theme.colors.css:7` `#232019`, `:97` `#ffffff`). The injected
  `!important` row hover therefore makes the hovered select read raised over raised, a ratio of 1.00, which is below
  `CONTRAST_THRESHOLD` 1.1 (`stateContrast.mjs:19`) and gives `fail`. With the rest read it compares raised against the
  resting backdrop, the same reading the existing "step row" control passes on today. So the red-first claim holds, and
  so does red under the 3.1 mutation. Asserting `fail` rather than "not pass" rules out an `unresolved` red. The
  `.spine-row--selected` class exists (`SpineStepRow.tsx:143`), so the `:not(.spine-row--selected)` locator is
  well-formed. No other stylesheet sets a `.spine-row` hover.
- D7: `openPipeline` (`e2e/support/hel1582Phone/seed.ts:198-208`) uses a bare `page.goto` and then a `data-theme` wait.
  `gotoAndAwaitAppBoot` (`e2e/support/appBootWait.ts:13`) is a drop-in that waits up to 30 s for GET `/api/auth/me`. No
  caller of this `openPipeline` routes or aborts `/api/auth/me`. The only `auth/me` route in e2e is in
  `hel1572-appearance-preferences-type-style-no-flash.spec.ts`, which does not use it.
- AC coverage: AC1 is covered by D1-D4 and task 2.1. AC2 is covered by D5, D6 and tasks 1.2 and 3.1, red before and
  after the mutation. AC3 is covered by D8 and task 2.3. The driver note on the boot wait is covered by D7 and task 2.2.
  I found no scope drift. There is no API or schema change, so no contract delta is needed.
- Spec delta: `openspec validate hel1582-contrast-hovered-backdrop --strict` reports "Change is valid". The ADDED
  requirement's name does not collide with an existing one in `openspec/specs/pipeline-detail-mobile-layout/spec.md`.
- Placeholders: none. Each task has a verification signal and a saved evidence file. D3 and D4 tell the executor to
  probe first and stop and report on a surprise.

### Verdict: CONFIRM

### Non-blocking notes
- The "~46 spec files" caller count (proposal Impact, D7) is wrong. Several unrelated helpers are also named
  `openPipeline` (hel1608, hel2033, hel1661, hel1734, hel1631). The `hel1582Phone` `openPipeline` is used by 9 spec
  files plus `support/hel1582Phone/c8.ts` and `maximal.ts`. The risk is smaller than stated, but correct the count in
  the PR text. One caller, `hel1668-phone-sheet.spec.ts`, has the known candidate flakes :184 and :217. If it is one of
  the D7 sample runs, report any failure against the flake list and do not mask it.
- The spec delta ADDs a new requirement. The proposal says the existing "Phone touch floor and state contrast"
  requirement "gains the rule". Both forms are valid. A MODIFIED delta on that requirement would read more tightly.
- The design says the rest read happens "with the pointer parked at (0,0)". No explicit park happens before the first
  control's rest read. This does not matter once the read moves inside the state loop.
- `registerAndLogin`'s `page.goto("/dashboards")` (`support/auth.ts:91`) is not moved to the boot wait. That is
  correctly out of scope, because it is shared by every spec.
