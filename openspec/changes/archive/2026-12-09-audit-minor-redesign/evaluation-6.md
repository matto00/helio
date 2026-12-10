## Evaluation Report: final pre-push round 2 (evaluation-6.md)

**What I reviewed:** HEAD 039d196bd7043f8458c9eab3083b98fc276fc9f4, which sits on 31f3e9161. The diff touches only `e2e/hel1306-chart-reference-lines-render.spec.ts`. It is evaluation-5 option B: a left-edge-vs-label-width pin and a rewritten comment.

**How I ran it:**
- **Database:** a throwaway Postgres. Every e2e run went through the guarded runner, which refuses unless `DATABASE_URL` is `127.0.0.1:55462/helio` and then confirms that database with psql (`throwaway-db-ok` appears in each log).
- **Servers:** my own, keyless, on 7462/10369.
- **Product mutations:** run in a throwaway worktree detached at 039d196bd, now removed.
- **Load:** `nice -n 19`, 2 workers.
- **Hands off:** I never read `.env`, and nothing in the delivery worktree was edited or committed.

### Phase 1: Spec Review: PASS

Issues: none. This is a test-only change, and it answers evaluation-5's single change request (option B).

### Phase 2: Code Review: PASS

**Gates:**

| Gate | Result |
| --- | --- |
| `npm run lint` | 0 |
| `npm run format:check` | 0 |
| `tsc -p e2e/tsconfig.json --noEmit` | 0 |

Nothing outside `e2e/` changed, so I did not re-run Jest.

**1. A product-path red at 1440.** I mutated `applyReferenceMarks`' returned `grid` with `left` on the marked chart only, the same site as evaluation-5.

| Mutation | 1440 result | 375 result |
| --- | --- | --- |
| `left: 40` (plot left 36 → 40) | Fails 2 of 2 on the new pin: `plot left edge 40 vs 29 must differ by the label widths 21 vs 14`, off by 4.0 (`c6-redL.log`) | Unchanged |
| `left: 38` (2px) | Fails 2 of 2, off by 2.0 (`c6-redL2.log`) | Unchanged |

- At 1440 the right edge stays at 1034 and the bar ratio is 0.989. So without this pin, `left: 40` passed in evaluation-5 (`c5-redL.log`); the new pin is what catches it.
- At 375 the compact pass sets the grid, so this product-path mutation changes nothing there and those 2 tests pass. The executor's 375 red came from a test-side post-render `setOption`, which the product cannot do at that width. I accept 375 as product-path-unmutable through this site.

**2. The label measurement reads real rendered labels.**
- It filters zrender's display list for text elements whose text equals one of the y-axis scale's tick values, then takes the widest `getBoundingRect().width`. Nothing is hard-coded.
- Green run at 1440: the marked chart has 6 labels (ticks 0–100 by 20), widest 21px; the plain chart has 5 (0–40 by 10), widest 14px. At 375 the widths are 18 and 12.
- The counts equal the axis tick counts exactly. No bar, mark-line or band label is matched in this fixture.
- The plot-left difference equals the label-width difference: 7 = 21−14 at 1440, and 6 = 18−12 at 375. That confirms the executor's green numbers (`c6-green.log`).

**The `count > 0` guard can fail.** I mutated the product to hide the marked chart's value-axis labels (`axisLabel: { show: false }` on the returned `[axisKey]`). The spec fails 4 of 4 on `marked chart value-axis labels found`, received 0 (`c6-redLabels.log`).

**3. The comment now matches what the checks catch.**
- The four bullets are the right-edge pin, the left-edge-vs-label pin (1px), the ratio equality (0.005) and the 0.95 floor. Each describes its own assertion's reach.
- My evaluation-5 mutations confirm the right-edge pin and the 0.95 floor. This round's mutations confirm the left pin and the label guard. Evaluation-4's carrier-bar mutation confirms the ratio floor.
- The comment no longer claims top or bottom coverage, and it makes no claim about 375.

### Phase 3: UI Review: PASS

Issues: none. `hel1306-chart-reference-lines-render` at HEAD (unmutated) passed 4 of 4, light and dark, at 1440 and 375 (`c6-green.log`).

### Overall: PASS

### Non-blocking Suggestions
- **Label matching could pick up other text.** Labels are matched by text equality with tick values, so a future bar value label or mark label whose text equals a tick (e.g. `"40"`) would also be counted. It cannot inflate the max beyond a tick of the same text, so the pin holds. Filtering on the axis's own label group would be more robust if the fixture grows.
- **No top or bottom check.** The opening line, "The marks must not change the plot", is broader than the assertions: no top or bottom check exists. That is harmless for bar width, which is the spec's subject.

**Evidence,** persisted under `.concertino/runs/HEL-2030/evidence/e2e-evidence/HEL-2030/`: `c6-green.log`, `c6-redL.log`, `c6-redL2.log`, `c6-redLabels.log`.
