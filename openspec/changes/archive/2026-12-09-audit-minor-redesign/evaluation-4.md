## Evaluation Report: CI-fix round (evaluation-4.md)

HEAD reviewed: 43cc30b39f70e5daf57dbdbf2f7a439bece87bce, which sits on 1488e32ad. Diff 1488e32ad..43cc30b39 covers 7 files:
- the hel1306 and hel1307 specs
- three contrast-guard support files
- `modalScrollExtent/measure.ts`
- `HomePage.glance.css`

Run setup:
- **Database:** a throwaway Postgres.
- **Servers:** my own, on 7462/10369, started and stopped with the concertino scripts.
- **Backend:** started keyless (`ANTHROPIC_API_KEY=""` exported, so `.env`'s value is not forwarded by `DevEnv.runEnv`). I never read `.env`.
- **Caps:** 2 Playwright workers, `nice -n 19`.

The mutation reds ran in a throwaway worktree, detached at 43cc30b39. It is now removed. The delivery worktree was never edited.

### Phase 1: Spec Review: PASS

Issues: none.
- The Home "Recently changed" hover wash brings the feed in line with the existing state-rung rule and with the Up next rows.
- The active-tab "no whole-tab wash" is already a recorded design decision on this branch (DESIGN.md, the dashboard tab **Hover** bullet: "the active tab gets no whole-tab wash"). It is not new behaviour invented to pass a check.

### Phase 2: Code Review: PASS

**Gates (fresh, at 43cc30b39):**

| Gate | Result |
| --- | --- |
| `npm run lint` | 0 |
| `npm run format:check` | 0 |
| `npm run check:tokens` | 0 |
| `tsc -p e2e/tsconfig.json --noEmit` | 0 |
| full frontend Jest | 1127/1127 suites, 11617 tests |

**Claim-by-claim:**

1. **Home recent-row hover: verified.**
   - `HomePage.glance.css` adds `--app-surface-soft` (light) and `--app-surface-strong` (dark) on `.home-recent__row:hover`. These are the same rungs `.home-upnext__row` uses (`HomePage.cards.css:74,189`).
   - All 5 contrast-guard specs pass (light and dark).
   - Nit: the dark rule is in a second `@media (hover: hover)` block. It could sit in the first.

2. **Active-tab guard exemption: verified, and principled.**
   - **Narrowness.** The exemption needs both the identity token `[dashboard-tab__button]` and `[current]`. `[current]` is set only from `aria-selected="true"` or a real `aria-current` (`partition.ts`). No other exemption changes; they key on class tokens and are unaffected by the extra suffix.
   - **Principle.** Base gave the active tab's name button a soft/strong wash. This branch removed it by design, as DESIGN.md records, so the exemption encodes a documented decision. It does not mask a defect.
   - **Mutation red, with a caveat.** In the throwaway tree I removed the inactive tab's whole-tab wash: `.dashboard-tab:not(.dashboard-tab--active):hover` replaced by a never-matching selector. Results:
     - **The contrast guard did NOT go red:** 40 of 40 guard tests passed (`c4-red1.log`). The guard's fixture opens one dashboard, so the only tab it hovers is the active one (`button[role=tab] "HEL-866 Guard Dashboard" [dashboard-tab__button] [current]`). The guard has never measured an inactive tab, on base or here.
     - **The inactive-tab hover IS caught elsewhere:**
       - `e2e/hel1735-feature-hover-desktop-hover.spec.ts` "T: hover unchanged" failed 2 of 2, light and dark (`c4-red2.log`).
       - `DashboardTabBar.css.test.ts` failed 1 of 20 (Jest, in the throwaway tree).
     - So the exemption removes no coverage that existed. But the new comment in `finish.ts` ("so an inactive tab's hover ... stays asserted") implies the guard asserts something it does not. See the suggestions.

3. **`settleAnimations`: verified.**
   - `panel-scroll-fade` with `animation-timeline: scroll(self)` exists only on this branch (`git grep` at base finds none). A scroll-driven animation never resolves `finished` while its scroller sits short of the end.
   - The new filter skips only animations whose `timeline` is not `document.timeline`. Every CSS animation, CSS transition and default `element.animate()` runs on `document.timeline`. Nothing in `frontend/` or `e2e/` creates a `DocumentTimeline`, `ScrollTimeline` or `ViewTimeline` (`git grep`, 0 hits).
   - So no clock animation can be left un-awaited. All 6 `hel1774-modal-scroll-*` specs pass.

4. **hel1306 bar width: verified, and the new assertion can still go red.**
   - **Cause.** This branch replaces the chart grid's `containLabel` with ECharts 6 outer bounds (`buildChartOption.ts`, `CHART_OUTER_BOUNDS`). The plot's left edge now follows the value-axis label width. Measured, keyless, green run:

     | Width | marked `gridX` | plain `gridX` | marked bar | plain bar | ratio |
     | --- | --- | --- | --- | --- | --- |
     | 1440 | 36 | 29 | 137.724 | 138.69 | 0.993 |
     | 375 | 37 | 31 | 38.088 | 38.916 | 0.979 |

     The bar loss matches about 7px of plot width spread over five categories. The executor's explanation holds.
   - **Red M1, the regression the spec exists for.** Carrier series `type: "line"` changed to `"bar"`. The spec failed 4 of 4, at `expect(info.barWidth / plain.barWidth).toBeGreaterThan(0.95)` with received **0.5003** (bar 69.38 vs 138.69) (`c4-red1.log`).
   - **Red M2, a subtler real shrink.** The marked chart only, `grid.right: "8%"`. The spec failed 2 of 2 at 1440 with received **0.9217** (`c4-red3.log`). At 375 the compact pass overrides the grid, so M2 had no effect there and those 2 tests passed. That is a property of the mutation, not of the spec.
   - **What was lost.** At 1440 the old spec asserted exact equality. The new one tolerates up to a 5% shrink, so a marks-induced shrink under 5% at desktop would now pass. Every plausible carrier regression found so far is at least 33% (an extra bar column), and the 375 case already used 0.95. I judge the spec still fit for its purpose. A tighter alternative is in the suggestions.

5. **hel1307 layers: verified against the CSS.**
   - `TableRenderer.css` pinned tone rules are now three layers: `linear-gradient(wash, wash)`, then `var(--canvas-fill-layer, none) 0 0 / var(--canvas-fill-size, auto)`, then `var(--panel-surface, var(--app-surface))`.
   - On the default plain canvas, `--canvas-fill-layer` is unset, so the computed `background-image` is `linear-gradient(...), none, none`.
   - `hel1307-conditional-formatting.spec.ts` passes.

**Keyless inference: confirmed.**
- In the full-run log, failure 1 is `hel1743-insight-refresh.spec.ts:95`: `Expected: "failed"  Received: "ok"`. An `ok` insight attempt requires a successful model call, so that backend had a key.
- Against my backend started with `ANTHROPIC_API_KEY=""`, all 9 hel1743, hel1744 and hel1746 drawer tests passed (`c4-green.log`).

### Phase 3: UI Review: PASS

Issues: none. Affected specs against the unmutated HEAD, keyless backend:
- hel1306 render and editor
- hel1307
- all 5 `state-surface-contrast-guard-*` specs
- `focus-presence-guard`
- all 6 `hel1774-modal-scroll-*` specs
- hel1743, hel1744 and the hel1746 drawer

Result: **105 passed, 4 skipped, 0 failed** (8.2 min). The 4 skips are conditional skips inside those specs; the same specs passed in CI.

Evidence, persisted:
- `.concertino/runs/HEL-2030/evidence/e2e-evidence/HEL-2030/c4-green.log`
- `c4-red1.log` (M1 + tab mutation)
- `c4-red2.log` (tab mutation vs hel1735)
- `c4-red3.log` (M2)

### Overall: PASS

### Non-blocking Suggestions
- `e2e/support/state-surface-contrast-guard/finish.ts`, the new exemption comment: "so an inactive tab's hover, which washes the whole tab, stays asserted" reads as if this guard measures inactive tabs. Its fixture has a single, active tab, so it never does. Reword it to say an inactive tab would not be exempt, and that inactive-tab hover is pinned by `hel1735-feature-hover-desktop-hover` ("T: hover unchanged") and `DashboardTabBar.css.test.ts`. Both are shown red by mutation above.
- `e2e/hel1306-chart-reference-lines-render.spec.ts:216-223` could pin the cause instead of a 5% band. Read `getRect().width` for both charts (it is already read for `x`), then assert `info.barWidth / plain.barWidth` equals `infoRect.width / plainRect.width` within about 0.005. The marks would then be allowed to change the bar only through the axis label width, at every viewport.
- `HomePage.glance.css`: merge the dark `.home-recent__row:hover` rule into the first `@media (hover: hover)` block.
