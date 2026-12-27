# Both tables on the merged batch tree (HEL-2271, HEL-2263, HEL-2272), 2026-12-27

Paths: `$N` is `.concertino/scratch/HEL-2263/new` and `$B` is `.concertino/scratch/HEL-2271/weights`, both in the main
checkout.

## Backend

Runs: HEL-2263's eleven `main` runs (`backend-regeneration.md`), plus two pull request runs of the batch, used **only for
suites the eleven do not have**, so every existing row stays the eleven-run mean:

| Run | pull request | head | suites taken |
| --- | --- | --- | --- |
| 51988566645 | #1596 (HEL-2271) | bf6f2d206 | its new suites |
| 52059620493 | #1600 (HEL-2272) | 279c4c624 | its new suites |

Each leg's reports were cut to its "Compile and test" step with `extract-fresh-junit.py` (`$B/tools/fetch.sh`, into
`$B/junit/`), and the 21 reports of suites without a row copied to `$B/new/<run>/`. The generator, unchanged:

```bash
python3 -I project/gen-test-suite-weights.py --setup project/test-suite-setup.tsv <eleven runs=$N/junit/...> \
  51988566645=$B/new/51988566645 52059620493=$B/new/52059620493 > project/test-suite-weights.tsv
```

The eleven runs alone reproduce HEL-2263's table byte for byte. Run twice: byte-identical. The diff is the header line and
21 new rows. One declared suite has no row and takes the default (75th percentile), as it has not run in CI yet:
`com.helio.api.routes.sources.WebhookSignedSyncModeSpec`.

## e2e

HEL-2263's 57 runs (`e2e-regeneration.md`, which alone reproduce its table byte for byte) plus run 51988566645
(14 legs, all green on attempt 1), with `--list` of the merged tree. Run twice: byte-identical. New row:
`hel2271-signed-webhook.spec.ts` 63 s (measured at bf6f2d206; the spec has grown since). Other rows move by a few seconds
with one more run in the median. HEL-2272 adds no browser spec. `batch-plan-17.txt`: 17 legs of 1432 to 1434 s, nothing
defaulted or stale.

## Headroom (`batch-judge6-merged.txt`)

`judge6.py` on the new table, with one added line for exactly the merged tree (`batch-judge6-merged.py`). Budget: the
heaviest group at most 5% over the mean, replayed slowest step under 840 s.

| Tree | Groups | Heaviest over mean | Slowest step, median / max | Runs over 700 s | over 840 s |
| --- | --- | --- | --- | --- | --- |
| merged batch, 1553 suites | 6 | 0.7% | 591 / 713 | 1 of 41 | 0 |
| merged batch, 1553 suites | 5 | 0.7% | 701 / 850 | 21 of 41 | 1 |

Six groups meet the budget. Limits of this figure: the new suites are judged on the same runs that gave their rows, and the
one suite without a CI run is judged at the default.

## Again after merging main at ab6773942 (HEL-2283, HEL-2294), 2026-12-27

e2e: the runs above plus `main` push run 52170120636 (178e3862a, HEL-2283; 14 legs, leg 8 green on attempt 2, its newest
report used), with `--list` of the merged tree; run twice, byte-identical. New rows:
`hel1774-modal-scroll-settings.spec.ts` 52 s and `hel2283-twitch-reconnect-disconnect.spec.ts` 236 s, one run each.
`batch-plan-17-r8.txt`: 17 legs of 1453 to 1456 s, nothing defaulted or stale.

Backend: the same inputs regenerate the same table; neither merged change adds a suite. `batch-judge6-r8.txt`: six groups
0.7% over the mean, slowest step median 591 s and max 713 s against 840 s, 1 of 41 over 700 s.

Reuse on `main` (HEL-2294): a reused `main` run has no test reports, so later regenerations take PR runs or full `main`
runs (`docs/ci-main-reuse.md`, "Timing data").
