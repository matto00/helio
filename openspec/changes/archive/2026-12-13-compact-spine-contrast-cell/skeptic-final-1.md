## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `e995d076464fddbfee951c414ab79987078bdec4`. The review base was resolved live with `resolve-review-base.sh` (main/origin), giving `138367ac5`, the merge-base after origin/main `19d6203be` was merged in. The diff covers 3 e2e files, `LiveOutputColumn.css` and the change docs. The evidence refs below are durable copies under `/home/matt/Development/helio/.concertino/runs/HEL-2110/evidence/.concertino/scratch/HEL-2110/skeptic-final/`.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned READY. I read the lane constraints and followed them:
  - lane DB `helio_hel2110` exported in the same command as start-servers and every Playwright run
  - ports 7542/10449 only
  - 2 Playwright workers
  - stopped the servers with `stop-servers.sh` (`STOPPED ports=7542,10449`, ports confirmed free)
- **AC1, cell in both themes:** `e2e/state-surface-contrast-guard-narrow-1000.spec.ts` registers `narrowWidths(1000)`. The new `NARROW_WIDTHS` entry is `{1000, 900, ["pipeline-detail"], compactSpine: true}`. The cell does three things:
  - seeds a second step so an unselected spine row exists
  - asserts the compact layout (`.spine-row__select` display `grid`)
  - asserts that the unselected row's menu trigger is stamped and inside a covered view
- **Green, re-run fresh on HEAD:** `2 passed (23.7s)`, light and dark. Both runs log `[HEL-2110 guard] unselected spine row menu trigger probed at 1000px`. Ref: `green.txt`. A ratio-logging run shows the unselected trigger (#12) passing at 1.179 in light.
- **AC2, red with HEL-2099's hunk reverted:** I applied `git show db6bf22f6 -- PipelineSpine.rowMenu.css` in reverse. That is only the 9-line `@media (hover: hover)` block. The run gave `2 failed`. Each theme's only failure was `button "" aria="Step actions for Limit rows" [popover__trigger] (#12) (hover) — ratio=1`. I then restored the file with `git checkout --` and the tree is clean again. Ref: `red.txt`. This independently reproduces the executor's `red-run.txt`.
- **No regression in the shared-helper edit:** the sibling parts `narrow-1100-768` and `narrow-390` gave `20 passed (1.7m)`. The edit is gated on `compactSpine === true`, so other cells cannot reach the new code.
- **AC3, cost:** each cell takes about 23 s wall time, and the file gets the shard default of a 48 s median. The executor's claims in measurements.md are consistent with my runtimes:
  - median 48 s
  - legs 1414–1419 s
  - the 1100-768 part unchanged
  - adding a separate part file instead of growing the heaviest one is sound

  I did not re-run `e2e-shard.mjs plan`.
- **Static checks:** prettier `--check` passes, `eslint --max-warnings=0` passes, and `tsc -p e2e/tsconfig.json` is clean on the changed files. `state-surface-contrast-guard-narrow.ts` is 241 lines, under the 400-line limit.
- **Toggle hover (design D6, constraint C1), judged visually.** I ran a temporary headless probe spec (deleted afterwards; the tree is clean) at 1000 px in both themes, plus a 1440 px pass.
  - **Label does not move:** the label text sits at x=560/y=870 at rest and on hover. That is the section's content edge, so it lines up with the step card's left edge and the "No Output yet" body text. The new 8 px padding is exactly cancelled by `margin-inline: -8px`. The box spans 552..630 and overhangs into the parent's 16 px side padding. The parent uses `overflow: auto`, but the overhang stays inside the padding, so nothing is clipped. The screenshots confirm it.
  - **Hover fill:** light is `rgb(255,255,255)` on the warm canvas, a visible white pill. Dark is `rgb(35,32,25)` (`--app-surface-raised`), a visible raised pill. The collapsed and open states look identical (`dark-1000-page-open-hover.png`). The open state moves the toggle from y=870 to y=840 only because the section grows; that predates this change, since the CSS edit touches no vertical property.
  - **Rung and tokens:** `--app-surface-raised` on an `--app-bg` backdrop is the rung DESIGN.md §A.2 gives for that backdrop. Only tokens are used (`--space-*`, `--app-radius-sm`, `--app-surface-raised`). The rule sits under `@media (hover: hover)` per HEL-1675. The focus ring is kept, and `border-radius` now lives on the base rule.
  - **1440 column eyebrow:** a `<span>`, not the button, so it is unaffected and still reads "OUTPUT" at the column's padding edge (`light-1440-page.png`).
  - Refs: `shots/light-1000-page-hover.png`, `shots/dark-1000-page-hover.png`, `shots/dark-1000-page-open-hover.png`, `shots/light-1000-page-rest.png`, `shots/light-1440-page.png`.
- **Driver claims:**
  - The cell uses `gotoAndAwaitAppBoot` (narrow.ts `registerNarrowCells`).
  - The width was measured, not assumed. The compact band is 769..1065 and 1000 sits 65 px from its upper edge. The assertion in the cell enforces this.
  - HEL-2112 is not folded in.

### Verdict: CONFIRM

### Non-blocking notes
- The pill's left edge (552) sits 8 px outside the card column edge (560). Most ghost buttons in the spine instead inset their text by 8 px. Here, keeping the label still was the explicit requirement, and the overhang reads cleanly in both themes. It is a style choice, not a defect.
- The dark hover ratio the guard reports (1.187) differs slightly from the DESIGN.md table value (1.161), which suggests the real backdrop there is not exactly `--app-bg`. It passes either way. This is a measurement curiosity only.
