## Evaluation Report: final pre-push round (evaluation-5.md)

- **HEAD reviewed:** 31f3e9161b44d1f2e0288a8484efadd111735b33.
- **Commits reviewed:** 6d3aa612b (my evaluation-4 suggestions), b94c0c219 (records evaluation-4) and 31f3e9161 (the skeptic-final-2 REFUTE).

How I ran it:
- **Database.** A throwaway Postgres. Every e2e run went through a runner that first refuses unless `DATABASE_URL` is the throwaway `127.0.0.1:55462/helio`. It then confirms the DB with `psql` (`throwaway-db-ok` is in every log) before Playwright seeds anything.
- **Servers.** My own, on 7462/10369, keyless, started and stopped with the concertino scripts.
- **Mutations.** In a throwaway worktree detached at 31f3e9161, which is now removed.
- **Caps.** `nice -n 19`, 2 workers.
- **Hands off.** I never read `.env`. I did not edit or commit anything in the delivery worktree. `ticket.md` and `skeptic-final-2.md` are untouched.

### Phase 1: Spec Review: PASS

Issues: none.
- `evaluation-4.md` was committed byte-identical to my persisted copy (`cmp`).
- The `finish.ts` comment is now accurate. It says the guard's fixture has only the active tab, and it names `hel1735-feature-hover` "T: hover unchanged" and `DashboardTabBar.css.test.ts` as the inactive-tab coverage. I showed both red in evaluation-4.
- The `HomePage.glance.css` fold is a pure move into the existing `@media (hover: hover)` block, with no rule change.

### Phase 2: Code Review: FAIL

**Gates (fresh, at HEAD):**

| Gate | Result |
| --- | --- |
| `npm run lint` | 0 |
| `npm run format:check` | 0 |
| `npm run check:tokens` | 0 |
| `tsc -p e2e/tsconfig.json --noEmit` | 0 |
| frontend Jest | 11617 passed |

**The executor's claims about hel1306**

| Claim | Result |
| --- | --- |
| Green: `plotRight` 1034/1034 at 1440 and 313/313 at 375 | Reproduced (`c5-green.log`). Plot widths are 998 vs 1005 and 276 vs 282. |
| Red with `grid.right: "3%"` on the marked chart only, at 1440 | Reproduced exactly. The spec fails 2 of 2 on `plot right edge 1014.62 vs 1034` (received 19.38). The bar ratio is 135.05 / 138.69 = 0.9738, so the 0.95 floor alone would have passed (`c5-redR.log`). The new right-edge pin closes the gap the skeptic found. |
| Red at 375, "311.37 vs 313" | Not reproduced at the mutation site I used (`applyReferenceMarks`' returned `grid`). At 375 the compact pass sets the grid, so the mutation had no effect there: 313/313, and 2 passed. The executor may have mutated a different site. This is not a spec defect, but the 375 red is unconfirmed. |

**Is the new comment accurate? No, in two places.** At `e2e/hel1306-chart-reference-lines-render.spec.ts:227-229`:

1. *"a marks-induced change to the right/top/bottom margin shows here"* is false for top and bottom. The pin compares `x + width`, and a top or bottom margin changes only `y` and `height`. Mutation `grid.top: 90` on the marked chart: **4 of 4 pass** (`c5-redT.log`). For a vertical bar chart, a top or bottom change does not affect bar width at all, so it is outside this spec's purpose. The comment should not claim it.
2. *"only the label side differs"* hides a real residual. A marks-induced change on the left (label) side cannot be told apart from the value-axis label width:
   - Mutation `grid.left: 40` on the marked chart: plot width 998 → 994, `plotRight` unchanged at 1034, bar 137.17. **4 of 4 pass** (`c5-redL.log`).
   - Any marks-induced left-side shrink under the 0.95 floor (about 5%, roughly 50px at 1440) is undetected.
   - evaluation-4 noted that 6d3aa612b removed 43cc30b39's `gridX` pin, and the skeptic flagged it again (skeptic-final-2.md:91-92). The right-edge pin does not restore it: nothing ties the left edge to the label width.

In addition, *"no bar-width assertion can see a pure plot-width change"* contradicts the third bullet. The `> 0.95` floor is a bar-width assertion, and it caught an 8% plot-width shrink (evaluation-4, M2, 0.9217).

### Phase 3: UI Review: PASS

Issues: none.

Against the unmutated HEAD, I ran `hel1306-chart-reference-lines-render`, all 5 `state-surface-contrast-guard-*` specs and `hel1735-feature-hover-desktop-hover`: **48 passed, 0 failed** (`c5-green.log`). These cover the Home recent-row hover after the CSS fold, and the guard exemption.

### Overall: FAIL

### Change Requests
1. `e2e/hel1306-chart-reference-lines-render.spec.ts:223-232`: make the comment state what the three assertions actually catch.

   **Option A: comment fix only, no code change.** Rewrite the bullets to say:
   - The right-edge equality catches a marks-induced change to the right margin, or any right-side mark that narrows the plot. It cannot see top or bottom margins, which do not affect bar width.
   - The ratio equality catches a change to the bar's share of a band, such as a carrier bar or a different gap.
   - The 0.95 floor catches any shrink over about 5%.
   - **Residual:** a marks-induced left-side change under about 5% is indistinguishable from the value-axis label width and is not caught. Measured: `grid.left: 40` passes.
   - Drop "top/bottom" and "no bar-width assertion can see a pure plot-width change".

   **Option B: close the residual.** Also pin the left edge to the label. For example, read the y-axis label rects from zrender on both charts and assert that `info.x - plain.x` equals the widest-label-width difference within 1px. Then keep the comment's "only the label side differs" claim.

   Either option is acceptable. A fails the gate only if the comment keeps claiming coverage that it does not have.

### Non-blocking Suggestions
- When re-reporting the 375 red, name the mutation site. A `grid.right` returned from `applyReferenceMarks` is overridden by the compact pass at 375. My run gave 313/313 there, not 311.37.

Evidence (persisted under `.concertino/runs/HEL-2030/evidence/e2e-evidence/HEL-2030/`):
- `c5-green.log`
- `c5-redR.log` (right 3%)
- `c5-redL.log` (left 40)
- `c5-redT.log` (top 90)
