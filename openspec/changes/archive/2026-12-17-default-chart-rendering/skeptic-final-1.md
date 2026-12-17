## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Commit `9e70c79add405f6bb0bf2dceec118049323a7579`, base `22acce0707fd27c80b05e2d9e74e1e39c8c0baf9` (resolved live).

Spawn guard: `assert-cwd.sh` printed `FAIL cwd-mismatch` (I inherited the HEL-1716 worktree). The orchestrator announced this and told me to
`cd` explicitly. I checked this worktree's HEAD, and that both servers run from it, and read or wrote nothing in the other worktree.

### What I verified (with evidence)

Run by me: 2791 tests in 255 suites under `features/panels/ui`, lint, typecheck and format:check, all exit 0; the three HEL-1566 e2e specs, 15 of 15.
I did not re-run the full jest suite or the production build.
I also built my own dashboards (20 charts, light and dark, 1440 and 390x844), looked at the pictures and read the drawn labels off the live charts.

| AC | Result | Evidence |
| -- | ------ | -------- |
| 1 legend | Met | `automaticLegend.ts`; single series has none; two-series bar and pie keep theirs; stored legend covered by unit tests |
| 2 labels | Every label drawn, but many are broken badly (change request 1) | `barCategoryLabels.ts`; pictures below |
| 3 plot height | Met | 496x194 canvas: plot starts at y 12 and labels end at the footer, both themes |
| 4 reference label | Met | `reserveReferenceLabelRoom`; "Goal" and "Budget" at 400 whole at both sizes, both themes |
| 5 snapshot | Met | The frozen snapshot is unchanged; the test applies only the two named differences |

The landing page's own "Points for, by team" and "Open issues by label" data look right at the half-width size.

### Verdict: REFUTE

The single-word label break looks like a rendering bug, with ordinary names, on default charts. No evaluation report mentions it.

| Data, size | Drawn |
| ---------- | ----- |
| 7 industries, half-width at 1440 | `Automotiv/e`, `Healthcar/e`, `Technolog/y`, `Governmen/t` |
| 8 departments, half-width at 1440 | `Marketin/g`, `Operatio/ns`, `Recruiti/ng`, `Engineer/ing` |
| Weekdays, 390 px | `Monda/y`, `Tuesd/ay`, `Frida/y`, `Sunda/y` |
| The landing page's "Open issues by label", 390 px | `enhancemen/t` |

A single leftover letter on its own line, with no hyphen, is what the ticket calls "unfinished". In two rows the split is not even needed:
"Automotive" is 60 px wide in a 65.0 px slot, and "enhancement" is 66 px in a 74.3 px slot. The spec says a word is split "only when it is longer than a
10 px line too". The fit misses this because it works from a canvas width rounded down to 32 px and a low plot estimate.

Pictures, under `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/skeptic-final/`:
`l2-light-1440-Seven.png`, `mix-light-1440.png`, `l2-dark-390-Weekdays.png`, `l2-light-390-Openissuesbylabel.png`.

### Change Requests

1. **Changes product behaviour.** `frontend/src/features/panels/ui/barCategoryLabels.ts`, `wrapCategoryLabel` (the `while` loop that splits a word at the
   line limit): never leave a tail of one or two characters on the second line, and never split a word without marking it. Either move the break earlier and
   add a hyphen (`Automo-/tive`, `Mon-/day`), or shorten the word on one line with an ellipsis (the tooltip has the full name). The hyphen
   keeps more of the name. Keep every label drawn, at most two lines and within the line limit. Names that already wrap at a space, `-`, `_` or `/` must not change.
2. **Changes product behaviour, or documents only; choose one.** Make the fit keep a word whole when the real plot holds it (the two cases above), or
   correct the spec sentence to say the split is decided on a conservative estimate, so a word that would just fit may still be split. With request 1 done,
   the second choice is acceptable.
3. **Tests only.** Add unit cases for the industries, departments, weekdays and `enhancement` lists asserting no unmarked break and no tail under three
   characters, plus one live e2e panel. `labelsFor` in `e2e/support/hel1566-chart-defaults.ts` and the test "accepts a mid-word break only when the 10px line
   breaks the word too" accept today's breaks, so they need updating.

### Non-blocking notes

- **Documents and a constant.** `ESTIMATE_BASE_UNDERSHOOT_PX` (14) is described as the most the plot can exceed the estimate with no axis names. With short value
  labels ("0" to "10") the real plot is 455 px against an estimate of 435.2 (19.8 px over). The effect is only more thinning near the limit; correct
  the comment and design.md D3, or the constant.
- **For HEL-1591.** The Helio board's "Throughput" panel fixture stores a legend, so it will show one if its canvas is taller than 179 px. At its current height it stays hidden.
- The only page errors were the 401 from `/api/auth/me` before login and a `localStorage` error from the test's own page isolation. Neither comes from this change.
