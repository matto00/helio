## Skeptic Report: final gate (round 2, skeptic-final-2.md)

- **Reviewed HEAD:** `b94c0c21912d0b5b003dc35a1d53cd94d73b723d`.
- **Base:** `a4e28f65fb935af1b921934415b521ee1e24739d`, resolved live with `resolve-review-base.sh`.
- **Focus:** the CI-fix range `1488e32ad..HEAD`. It is 7 non-openspec files: `43cc30b39` and `6d3aa612b`, plus `b94c0c219`, which only adds evaluation-4.md.
- **Spawn guard:** `READY ambient=<worktree> branch=task/minor-redesign-audit/HEL-2030`.

**Important: `6d3aa612b` has had no review.** evaluation-4.md reviewed `43cc30b39` and says so ("HEAD reviewed: 43cc30b39"). `6d3aa612b` then:
- rewrote the hel1306 assertion again,
- changed the finish.ts comment,
- moved the dark hover rule.

So this report is the first review of the hel1306 assertion as it now stands.

### What I verified (with evidence)

**Environment**
- I used a throwaway Postgres cluster on port 55471 in a fresh scratch dir. It is now stopped and deleted.
- Servers ran on ports 7462 and 10369, started with `start-servers.sh`. `assert-phase.sh servers` printed `PASS servers`. I stopped them with `stop-servers.sh` (`STOPPED ports=7462,10369`).
- The backend was keyless (`ANTHROPIC_API_KEY=""`). I did not read any `.env` file myself.

**Disclosure: one e2e run reached the shared dev DB (nothing was committed).**
- My first Playwright invocation did not export `DATABASE_URL`. So `e2e/support/db.cjs`'s psql seeding fell back to `backend/.env`, which points at the shared dev DB.
- **What was attempted.** Two `homeSeed` calls, from focus-presence-guard `/home` dark and light. Each is one `BEGIN; … INSERT INTO pipeline_runs … COMMIT;` with `ON_ERROR_STOP=1`. Both failed on the FK, because the pipeline exists only in the throwaway DB, so the transaction never committed.
- **Teardown.** I stopped that run with SIGTERM on its own Playwright process (exit 143, no teardown output). Had teardown run, `userCleanup` deletes only users whose id and email both match, and raises with nothing deleted otherwise. None of the run's users exist in the shared DB.
- **Net effect:** no committed writes to the shared DB.
- **Re-run.** I re-ran with `DATABASE_URL`, `DB_USER` and `DB_PASSWORD` exported in the same command. Before Playwright started, a guard asserted that `dbConnection()` resolved to `localhost:55471`.

**Fresh gates at HEAD**
- `lint`, `format:check`, `typecheck`, `check:tokens` and `tsc -p e2e/tsconfig.json`: all exit 0.
- Prettier on the 7 changed files: clean.
- Jest, the targeted suites for the changed areas (`features/home|DashboardTabBar|App.canvas|TableRenderer`, 2 workers): 33 suites, 273 tests passed.
- Affected e2e at HEAD, 2 workers, `nice 19`, throwaway DB. **108 passed, 4 skipped, 0 failed (8.4 min).** Specs covered:
  - hel1306 render and editor
  - hel1307
  - all 5 `state-surface-contrast-guard-*` specs
  - all 6 `hel1774-modal-scroll-*` specs
  - `hel1735-feature-hover-desktop-hover`
  - `focus-presence-guard`
  - `hel2030-home-key-numbers-load`
  - Log: `ref=/home/matt/Development/helio/.concertino/runs/HEL-2030/evidence/.concertino/skf2/skf2-e2e-green.log`.

**CI-fix change by change**

1. **Home "Recently changed" row hover (`HomePage.glance.css`): principled.**
   - The rows had no hover state at all. The contrast guard is right to fail a link row whose hover shows nothing.
   - The fix uses the same rungs as the sibling Up next rows:
     - light `--app-surface-soft`, the same as `HomePage.cards.css:186-188`;
     - dark `--app-surface-strong`, the same as `HomePage.cards.css:72` (DESIGN.md §3 state-rung rule for an `--app-surface` card).
   - Both rules now sit in one `@media (hover: hover)` block.
   - **Visual check, live, 1280, both themes.** The wash is visible and matches Up next. Light hover is `rgb(239,236,230)` on card `rgb(253,252,250)`. Screenshots:
     - `ref=/home/matt/Development/helio/.concertino/runs/HEL-2030/evidence/.concertino/skf2/skf2-home-recent-hover-1280-dark.png`
     - `ref=/home/matt/Development/helio/.concertino/runs/HEL-2030/evidence/.concertino/skf2/skf2-home-recent-hover-1280-light.png`

2. **Active-tab contrast-guard exemption: principled, and the label is now accurate.**
   - The product change ("the active tab gets no whole-tab wash") is in the original commit `dbf6e8310`. Both DESIGN.md:1121-1122 and `DashboardTabBar.css` record it. The exemption was not invented in the CI fix.
   - **Narrow.**
     - It is inside the existing `r.forced === "hover"` gate, so focus stays asserted.
     - It needs both `[dashboard-tab__button]` and `[current]`.
     - `[current]` comes only from `aria-selected="true"` or a non-`false` `aria-current` (`partition.ts`).
   - **It fired exactly where it should.** In the green log the only tab rows exempted are `button[role=tab] "HEL-866 Guard Dashboard" … [dashboard-tab__button] [current] (hover)`, once per theme.
   - The `6d3aa612b` comment now says the right thing: this guard's fixture has only the active tab, and inactive-tab hover is pinned by hel1735 and `DashboardTabBar.css.test.ts`. evaluation-4 showed both go red under mutation.

3. **`settleAnimations` time-based filter: principled.**
   - `animation-timeline: scroll(self)` is new on this branch: `git grep` at base finds none; at HEAD it appears in MarkdownPanel, PanelContent.layout, CollectionRenderer and TimelineRenderer.
   - A scroll-timeline animation's `finished` promise does not resolve on a clock.
   - No `DocumentTimeline`, `ScrollTimeline` or `ViewTimeline` is constructed anywhere in `frontend/src` or `e2e`. So `a.timeline === document.timeline` keeps every CSS animation, CSS transition and default `animate()`, and drops only the scroll-driven ones.
   - All 6 hel1774 specs pass.

4. **hel1307 expected layers: principled.**
   - Every pinned-tone rule in `TableRenderer.css` (lines 144, 156, 171, 183, 198 and 210) now lays `var(--canvas-fill-layer, none) 0 0 / var(--canvas-fill-size, auto)` between the wash and the panel surface. That is a real product change from this branch.
   - On the default plain canvas the variable is unset, so `linear-gradient(...), none, none` is the correct computed value. `App.canvas.test.ts:101` pins the three-layer shape.

5. **hel1306 bar-width assertion (`6d3aa612b`): NOT principled as written. It is labelled as catching something it provably cannot.**
   - **Cause of the CI failure: real.** Measured live at HEAD: plot width 998 vs 1005 at 1440 and 276 vs 282 at 375, and the bar ratio equals the plot ratio (0.9930 and 0.9787). The `100` vs `40` value-axis label explains it.
   - **What the new assertion checks:** `|barRatio − plotRatio| < 0.005` plus `barRatio > 0.95`.
   - **Why the equality adds almost nothing.** With auto bar width and a percentage `barCategoryGap`, the bar width is a fixed fraction of `plotWidth / categories`. So bar ratio equals plot ratio for any change that alters only the plot width, whatever its cause. The equality can only fail when the bar's share of a band changes, which is the carrier-bar case the 0.95 floor already catches.
   - **The comment claims the opposite.** It says "anything else (a carrier bar, a changed grid margin on one chart) breaks the equality". The grid-margin half is false.
   - **ECharts 6.1.0 probe** (the repo's own `frontend/node_modules/echarts`, SSR, five categories, the same outer-bounds grid shape). Output: `ref=/home/matt/Development/helio/.concertino/runs/HEL-2030/evidence/.concertino/skf2/skf2-hel1306-probe.out`; script: `…/skf2-hel1306-probe.cjs`.

     | Case | bar ratio | equality diff | equality | 0.95 floor |
     | --- | --- | --- | --- | --- |
     | Marks only | 0.9899 | 0.0000 | PASS | PASS |
     | Marked chart `grid.right: "3%"` | 0.9703 | 0.0000 | PASS | PASS |
     | Marked chart `grid.right: "8%"` | 0.9175 | 0.0000 | PASS | FAIL |
     | Bar-type carrier | 0.4987 | 0.4912 | FAIL | FAIL |

     A grid-margin change never breaks the equality. A marks-induced plot shrink under 5% passes both assertions.
   - **What was lost.**
     - Base asserted exact equality at 1440.
     - `43cc30b39` at least pinned `info.gridX > plain.gridX`, so the plot's left edge followed the label.
     - `6d3aa612b` deleted that pin and did not replace it. Nothing now ties the plot-width difference to the value-axis label, though the comment asserts that is its only source.
   - **The probe shows the discriminating check exists.** The plot's right edge (`x + width`) is identical between the label-only case and the plain chart (692 vs 692). It moves under a right-margin change (644 at 8%, 679 at 3%).
   - This is the "evidence-shaped non-evidence" pattern: a guard labelled as catching a mutation class it passes.

**No regression of rounds 1-3**
- The CI-fix range touches only the 7 files above:
  - no backend code,
  - no V156,
  - no schema,
  - nothing under `ui/grid/story` (0 path matches).
- The round-1 CONFIRM evidence for everything else (Jest 1127/1127, backend specs, the hel2030 load measurements, V156) is unaffected. The hel2030 load spec passed again at HEAD, as did the contrast guards and focus-presence on Home.
- **C1:** unchanged and still true. The CI fixes add no network path and touch no story code, and the flag gate (`=== "on"`) is untouched.

### Verdict: REFUTE

This is narrow: one test defect in an unreviewed commit. Everything else in the CI-fix range is principled and green.

### Change Requests
1. **`e2e/hel1306-chart-reference-lines-render.spec.ts:187-229`.** Make the bar-width pin catch what its comment says, and correct the comment.
   - In both `withChart` reads, read the grid rect's `x` and `width` (the code already reads `getRect()`).
   - Assert the plots' right edges are equal (`info.x + info.plotWidth` vs `plain.x + plain.plotWidth`, within 0.5px). This fails for any grid margin or right-side mark that the marks add.
   - Assert `info.x > plain.x` (the left edge follows the wider label).
   - Keep `|barRatio − plotRatio| < 0.005` and `barRatio > 0.95`.
   - Rewrite the comment so it says the ratio equality catches a change to the bar's share of a band (a carrier bar), and the right-edge equality catches a plot shrink from any other source. Drop the claim that the ratio equality catches a grid-margin change.
   - Verify the right-edge equality holds at 375 too: the compact pass sets the same insets for both charts.
   - Show it red: mutate the marked chart's grid (`grid.right` of 3% or a few px), so the new right-edge assertion fails while the 0.95 floor alone would pass. Record the mutation and the failing numbers in the evaluation.
2. **Process.** The commit that fixes CR1 and `6d3aa612b` both need an evaluator pass; evaluation-4 covered `43cc30b39` only. CI must then pass on the pushed HEAD: the branch has not been pushed past `1488e32ad`, so CI has never run the CI-fix commits.

### Non-blocking notes
- **Home recent-row hover.** The row has `padding: var(--space-2) 0`, so the wash sits flush against the pencil icon and the timestamp. The Up next rows do the same, so it is consistent. If either row ever gains a horizontal inset (with a matching negative margin), do both.
- **Inactive-tab hover is invisible to the contrast guard,** because its fixture has one tab. Coverage exists elsewhere (hel1735, the CSS test). Adding a second, inactive tab to the guard's fixture would make the guard itself measure it.
- **The e2e DB fallback is a hazard.** `db.cjs` silently falls back to `backend/.env` when `DATABASE_URL` is not in the Playwright process env, even when the servers under test run on a throwaway DB. Seeds then write to a different DB than the backend reads. It failed loudly here, on an FK. A seed with no FK dependency would have committed to the shared DB. Worth a MISTAKES.md entry or a mismatch check between the backend and db.cjs, as a follow-up.
