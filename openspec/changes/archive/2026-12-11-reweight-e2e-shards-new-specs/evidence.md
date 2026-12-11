# Evidence: reweight-e2e-shards-new-specs (HEL-2074)

All timings are from CI artifacts of main `ci.yml` runs of 2026-12-11, downloaded by artifact id (never a local run).
Raw outputs: `plan-before.txt`, `plan-after.txt`, `weights-stderr.txt` (empty: no result moved away from, or was dropped
from, the file a report names), this directory. Scratch (downloads, job timings, scripts) is in the main checkout's
`.concertino/scratch/HEL-2074/`.

## Run selection (D1) and the D3 branch

Run 48741413898 (e7acd522a, HEL-2048) finished `success` on attempt 2 before execution began (no polling needed), so
**the D3 branch that applied: hel2048 is weighted from main run 48741413898** (1 sample), not defaulted.

Runs used (all 8 reports per run, `weights` accepted every one: `unexpected == 0`, `flaky == 0`):

| Run         | Commit    | Attempt that produced the kept reports |
| ----------- | --------- | -------------------------------------- |
| 48741413898 | e7acd522a | 2 (leg 6 re-run; leg 6 attempt 1 failed) |
| 48733750326 | 0c65851a6 | 2 (leg 6 re-run; attempt 1 cancelled at the 25-min timeout) |
| 48723777012 | dd7ea5b03 | 2 (leg 6 re-run; leg 6 attempt 1 failed) |
| 48699523617 | 76649ba9f | 1 |
| 48693336002 | ae06224dc | 1 |

No replacement was needed (the expected set of D1). The five runs and no others are in the TSV header.

### Duplicate `playwright-json-shard-6` artifacts (D5 last bullet / D1)

Downloaded by artifact id, so which copy was kept is explicit, not whatever `gh run download` picked:

| Run         | Kept (id, created, report `stats.startTime`, unexpected)                          | Superseded (not used)                                                  |
| ----------- | --------------------------------------------------------------------------------- | ---------------------------------------------------------------------- |
| 48741413898 | 16502612113, 2026-12-11T08:59:19Z, 08:42:51Z, unexpected 0 (attempt 2, passing)    | 16499223491, 08:20:08Z, start 08:06:08Z, unexpected 1 (attempt 1, failed) |
| 48723777012 | 16493807731, 2026-12-11T06:41:19Z, 06:20:00Z, unexpected 0 (attempt 2, passing)    | 16491648403, 06:08:04Z, start 05:54:06Z, unexpected 1 (attempt 1, failed) |
| 48733750326 | 16499220152, 2026-12-11T07:57:18Z, 07:37:31Z, unexpected 0 (attempt 2, passing)    | none (attempt 1's leg 6 was cancelled and uploaded no JSON report)     |

For both duplicated runs the kept copy is the passing attempt's, so the fallback fetch (fetch a passing attempt's
artifact by id) was not needed beyond downloading by id.

## `--list` (D4)

`list.json` came from `npx playwright test --list --reporter=json --project=dev` on this worktree (after `npm ci`).
`weights --list` stderr was empty. The two split hel2034 add-source specs are reported by CI under the shared suite file
`support/hel2034-add-source-suite.ts` (the report's `file` for those tests), and `--list` attributes each test by title
path to the spec file that now contains it: `hel2034-add-source-spacing.desktop.spec.ts` and
`...phone.spec.ts`. Both therefore have a weight from all five runs, not a default.

## Before / after `plan` (task 2.1 / 2.6)

Legs: 8. "Weighted" is the leg's sum of weights in seconds.

| Leg | Before: files / weighted s | After: files / weighted s |
| --- | -------------------------- | ------------------------- |
| 1   | 29 / 1788                  | 29 / 1979                 |
| 2   | 29 / 1788                  | 29 / 1978                 |
| 3   | 30 / 1788                  | 30 / 1981                 |
| 4   | 29 / 1787                  | 30 / 1981                 |
| 5   | 29 / 1787                  | 30 / 1978                 |
| 6   | 29 / 1787                  | 29 / 1977                 |
| 7   | 30 / 1790                  | 29 / 1977                 |
| 8   | 30 / 1789                  | 29 / 1977                 |
| Total | 14,304                   | 15,828                    |

- **Defaulted specs: before 13, after 0.** (Before: the 13 specs listed below, each at the 46 s median default. After: the
  `plan` output has no `defaulted` line and no `(defaulted)` marker.)
- Spread of leg totals: before 1787-1790 s (3 s), after 1977-1981 s (4 s). The totals rose 1,524 s: the 13 specs
  that were counted at 46 s each (598 s) now carry measured weights summing to 919 s (+321 s), and the remaining +1,203 s
  is the other rows re-medianed over five newer runs (HEL-2067's table came from other runs; this change did not
  separate runner drift from spec changes as the cause). The before plan was balanced on stale
  inputs, which is why the legs CI ran slowest (see `profile.md`) differed from the plan's near-equal totals.

## The 13 specs merged since e1b5d362b (D2 / D3, task 2.7)

Samples = how many of the five runs contain the spec; weight = median over those runs of the per-run summed duration.

| Spec                                                    | Samples | Weight (s) | Runs                                                       |
| ------------------------------------------------------- | ------- | ---------- | ---------------------------------------------------------- |
| hel2033-pipeline-resizable-panes-fit-and-chart.spec.ts  | 4       | 119        | 48741413898, 48733750326, 48723777012, 48699523617         |
| hel2033-pipeline-resizable-panes-handles.spec.ts        | 4       | 248        | same four                                                  |
| hel2033-pipeline-resizable-panes-screenshots.spec.ts    | 4       | 53         | same four                                                  |
| hel2034-add-source-spacing.desktop.spec.ts              | 5       | 58         | all five (via `--list`, from the shared suite file)        |
| hel2034-add-source-spacing.phone.spec.ts                | 5       | 42         | all five (via `--list`)                                    |
| hel2034-button-groups.spec.ts                           | 5       | 38         | all five                                                   |
| hel2034-panel-header-box.spec.ts                        | 5       | 20         | all five                                                   |
| hel2034-steps-lane-clearance.spec.ts                    | 5       | 40         | all five                                                   |
| hel2035-resource-folders-layout.spec.ts                 | 2       | 70         | 48741413898, 48733750326                                   |
| hel2035-resource-folders.spec.ts                        | 2       | 145        | 48741413898, 48733750326                                   |
| hel2047-audit-server-sort.spec.ts                       | 3       | 54         | 48741413898, 48733750326, 48723777012                      |
| hel2048-home-output-kind-glyph.spec.ts                  | 1       | 25         | 48741413898 (D3: it was green and was included)            |
| hel2064-live-grid-locator.spec.ts                       | 5       | 7          | all five (was weighted 46 s as a default; measured 7 s)    |

(The ticket's 5-run target is not met for hel2033 (4), hel2035 (2), hel2047 (3) and hel2048 (1): they merged after the
older runs, per the owner ruling of 2026-12-11. One- and two-sample weights carry more noise, design Risks.) HEL-2029's
specs are not merged on main and are not in the table (non-goal).

## Capacity check (D5, task 2.8)

Measured on the five runs (script output in `.concertino/scratch/HEL-2074/analysis.txt`; per leg, from each leg's own
successful attempt's job start, never the run's start):

- R = summed test durations / Playwright wall, per run: 1.975, 1.977, 1.974, 1.977, 1.973; mean **1.975**.
- Job overhead (job wall minus Playwright wall), all 40 legs: min 2.4 min, median 3.2 min, **max 3.8 min** (147-226 s).
- Predicted job minutes for a leg = weighted s / R / 60 + max overhead (3.8 min).

After-plan prediction (legs 1977-1981 s weighted): every leg 20.4-20.5 min; **predicted max 20.5 min, predicted mean
20.5 min.** This is under the 22.5-min bar, so the D5 pre-PR trigger did not fire and no escalation was raised.
The balanced mean is set by total suite time (15,828 s over 8 legs), not by the weights; it is the "about 20 min" of design
Goals and above the 20-min line of the e2e-ci-sharding headroom requirement (design D8, unchanged by this change).

For comparison, the measured job max per before run was 23.6, 23.3, 24.9, 24.8 and 22.8 min (`profile.md`).
