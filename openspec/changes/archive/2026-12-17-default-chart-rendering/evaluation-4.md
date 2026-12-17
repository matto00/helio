## Evaluation Report — Cycle 4 (evaluation-4.md)

Commit `8b068e99f63f63bd0fb62ef426a1961c3efd9d5e`, base `6b17fc47f789b7136b02950811b31a59e7993535` (resolved live, still the head of main). Extra round
limited to the three change requests of evaluation-3.

Spawn guard: `assert-cwd.sh` printed `FAIL cwd-mismatch`, because the directory I inherited was the HEL-1716 worktree. The orchestrator had announced
this and told me to use absolute paths. I checked this worktree's branch and HEAD directly and ran every command from it; nothing
was read from or written to the HEL-1716 worktree.

### Status of the evaluation-3 change requests

| # | Request | Changes product behaviour | Status |
| - | ------- | ------------------------- | ------ |
| 1 | Fit at 5 characters where the conservative estimate rejected a plot that holds them | **Yes** | Done for 8 of the 9 rows; the ninth is covered by a new spec clause (below) |
| 2 | Tighten the wide-letters e2e test | No (test only) | Done |
| 3 | Unit tests and design.md | No (tests and documents) | Done |

### Phase 1: Spec Review — PASS

**Rows from evaluation-3.** Re-run in light and dark with identical results. All rows draw 8 of 8 labels, apart and inside the canvas, except
"API endpoint (checkout flow)" alone (278 px), which still draws 2.

**Is leaving that row justified? Yes.** I served the current code with the 31 px step remainder allowed. That row then draws 8 of 8, but plots of
248.5, 256.5 and 256 px change from 2 whole labels to 4 shortened ones with every other label skipped. This is what the
executor reported.

**Is the new spec clause honest and narrow? Yes.** It permits thinning on a plot "so close to that width that the chart's 32 px width step cannot
tell whether it holds them". I swept viewports from 1344 to 1480 px in 8 px steps with 8 name pairs (144 readings). No chart was thinned
outside the clause. The clause can reach plots of at most 303 px; the widest thinned plot I saw was 290 px. At the 496 px spec size it applied
to three of the names I tried, all x names of 22 to 28 characters (274, 277 and 278 px).

**Against the ticket: acceptable.** AC2 concerns the default half-width panel, where all labels show. The remaining row needs a stored 28-character axis
name, and it looks the same as before this change. AC1, AC3, AC4 and AC5 are not touched by this round, and their tests pass.

### Phase 2: Code Review — PASS

- Gates run by me on this commit (vite 8.1.7): lint, format:check, typecheck, check:openspec and the production build pass; jest 1377 root and 12995
  frontend tests pass. `check:hosting-headers` and its selftest pass. No backend file is changed by this branch.
- **The tightened e2e is not vacuous.** I ran that test with the 193b995bb version of `barCategoryLabels.ts` served to the browser. It fails, naming all
  four panels (plots of 314, 311.5, 315.5 and 299 px, each with 2 labels). On the current code it passes, and it asserts that the last two plots are at least 272 px.
- The allowance is computed from named parts and checked against all 24 measured plots. No changed file is over 400 lines.

### Phase 3: UI Review — PASS

- **E2E:** 78 of 78 pass (the HEL-1566 specs, the hel1573 chart entrance and grid specs, and the chart specs from cycle 3).
- **Readability:** forced 5-character labels are small but legible on two lines, and not clipped. Checked in normal 5-row panels and in compact panels
  at 1200, 430 and 390 px viewports, with at least 7 px below the label. At 360 px the plot is 261 px and thins, as allowed.
- **Content-Security-Policy:** on main the full policy is report-only. I served the production build with the `firebase.json` headers and that policy
  *enforced*. The grid, fullscreen, a dashboard switch, the editor preview and the tooltip all worked with no violation. A control inline
  script was blocked and recorded, so the check can fail. The entrance still played once everywhere, with no canvas mismatch.
- The only console errors were a 401 and a 404 on load, which I also saw in cycle 1 and have not traced.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

1. **Some plots just under 272 px now get the result the design says it avoids.** (Would change product behaviour.) "Customer acquisition source" +
   "Revenue" draws 4 shortened labels, every other one skipped, at canvas widths 480, 484 and 488 (plots of 262 to 270 px, viewports 1408 to 1424). At
   496 px the capitals pair "2025-2026 Q4 FORECAST" + "2025-2026 Q4 TOTAL" does the same at 262 px, where 193b995bb drew 2 whole labels. The spec allows
   thinning at these widths and the case is rare, so this does not block.
2. **Correct design.md D3 to say so.** (Documentation only.) It says that without the remainder "those plots keep today's thinning". That is true for the
   10 plots measured, but not for every plot under 272 px.

Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval1/`: `eval4-probe.txt`,
`eb-skip-0-q0.png` (suggestion 1) and `eb-390-c4.png` (compact panel at 390 px).
