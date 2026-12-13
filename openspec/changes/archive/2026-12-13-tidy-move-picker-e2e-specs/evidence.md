# HEL-2114 evidence

Lane DB `helio_hel2114`, dev 7546, backend 10453, Playwright 2 workers, `nice -n 19`. Pinned + Sheet + States run together.

## Runtime (design D5)

The machine's load varied between runs (other lanes), so the pair below was run back to back at the same load.

| Run | Tests | Wall | Pinned (sum of test durations) | States | Sheet |
|---|---|---|---|---|---|
| Before, first (quiet machine, task 1.1) | 24 | 1.1 m | 43.1 s | 11.2 s | 76.7 s |
| Before, paired (changes stashed) | 24 | 1.4 m | 50.4 s | 11.9 s | 96.3 s |
| After, paired (immediately after) | 18 | 59.9 s | 13.1 s | 12.2 s | 84.4 s |
| After, earlier (load heavier) | 18 | 1.3 m | 18.3 s | 16.1 s | 113.3 s |

After does not exceed before at equal load (59.9 s vs 1.4 m wall; six 390 px Pinned tests removed). States is flat
within noise (11.9 s vs 12.2 s): the ~0.16 s settle replaces the 400 ms wait but adds the `:hover` polls.

## Red run (task 1.2, D4)

`red-run.txt`: the mutation `expect(cancelAtRest.bg).toBe(cancelRest.bg)` against the unchanged reads went red in
both themes with mid-transition values (`rgba(239, 236, 230, 0.686)` light, `rgba(38, 35, 32, 0.463)` dark).
After the fix (`settled`), the same mutation with `--repeat-each 3` was green: 6 passed (24.7 s). Mutation then removed.

## Mutations of task 3.2 (temporary, none committed), Sheet file, all red on all six theme x table cells

Measured from the `M|` log: every cell has scroller 0..390, buttons left 12 / right 378 (inset 12 each side), width 366.

| Mutation | Result |
|---|---|
| (a) no `scrollLeft` assignment | red, 6 of 6: `the table was scrolled sideways before opening the picker` Expected > 0, Received 0 |
| (b1) opener walk starts at `document.body` | red, 6 of 6: `no overflow-x: auto ancestor` |
| (b2) group walk starts at `document.body` | red, 6 of 6: `no overflow-x: auto ancestor` |
| (c) G8 `b.left >= scroller.left + 13` | red, 6 of 6: `Raw left edge inside the scroller` Expected >= 13, Received 12 |
| (c) G9 `b.right <= scroller.right - 13` | red, 6 of 6: `Raw right edge inside the scroller` Expected <= 377, Received 378 |
| (d) G11 floor 1000 | red, 6 of 6: `Raw width` Expected >= 1000, Received 366 |

No cell failed to overflow (the sideways-scroll precondition `scrollLeft > 0` held on all six cells), so design D2's
skip clause was not used. Mutations were restored by edit; the final diff carries none.

## Gates

prettier --check, eslint --max-warnings 0 on the four files, `npm run typecheck` (frontend) and
`tsc --noEmit -p e2e/tsconfig.json`: all exit 0. Line counts: Pinned 69, Sheet 258, States 116, Helper 146.
Final run (after prettier --write on Sheet, formatting only): 18 passed.
