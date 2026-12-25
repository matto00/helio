# HEL-2152: e2e shard weights: record the after-profile and regenerate for the newest specs

## Description

Left over from <issue id="60b33a7b-0a9d-45cc-b19e-c0aa79bca5b0" label="HEL-2131" href="https://linear.app/helioapp/issue/HEL-2131/regenerate-e2e-shard-weights-from-post-reset-main-runs" /> (1a3c8c17a), which regenerated `e2e/shard-weights.tsv` from 14 first-attempt-green main runs:

1. Some specs are not covered well by those weights:
   * `hel2107-folder-header-heights` was weighted from runs before <issue id="521b559d-8031-4b6c-bc47-0819b5d645d9" label="HEL-2127" href="https://linear.app/helioapp/issue/HEL-2127/folder-headers-at-phone-width-match-item-row-height-and-the-unfiled" /> rewrote it.
   * `hel2039-chat-opens-at-latest` has only 2 samples, and `hel2038-converse-cutoff-recovery` only 4.
   * Specs merged after <issue id="60b33a7b-0a9d-45cc-b19e-c0aa79bca5b0" label="HEL-2131" href="https://linear.app/helioapp/issue/HEL-2131/regenerate-e2e-shard-weights-from-post-reset-main-runs" /> get the median default. That includes <issue id="8231f1e1-4e19-4c17-9857-fbffbe6d1b40" label="HEL-2040" href="https://linear.app/helioapp/issue/HEL-2040/render-markdown-in-assistant-replies" />'s and <issue id="01fa4512-01e5-4c4b-93a0-9f6e5b3623ee" label="HEL-2125" href="https://linear.app/helioapp/issue/HEL-2125/audit-table-at-390-px-clips-the-focus-ring-of-a-long-id" />'s.
2. The e2e-ci-sharding spec asks for a profile of at least 5 sequential main runs after a regeneration. That profile has not been recorded. <issue id="60b33a7b-0a9d-45cc-b19e-c0aa79bca5b0" label="HEL-2131" href="https://linear.app/helioapp/issue/HEL-2131/regenerate-e2e-shard-weights-from-post-reset-main-runs" />'s before-profile is in its archived change (`profile.md`).

**Start only once** <issue id="8231f1e1-4e19-4c17-9857-fbffbe6d1b40" label="HEL-2040" href="https://linear.app/helioapp/issue/HEL-2040/render-markdown-in-assistant-replies" /> and <issue id="01fa4512-01e5-4c4b-93a0-9f6e5b3623ee" label="HEL-2125" href="https://linear.app/helioapp/issue/HEL-2125/audit-table-at-390-px-clips-the-focus-ring-of-a-long-id" /> have merged and main has at least 5 first-attempt-green runs after them.

## Acceptance criteria

* The after-profile of <issue id="60b33a7b-0a9d-45cc-b19e-c0aa79bca5b0" label="HEL-2131" href="https://linear.app/helioapp/issue/HEL-2131/regenerate-e2e-shard-weights-from-post-reset-main-runs" />'s weights is recorded: per-leg times over at least 5 first-attempt-green main runs, compared with the before-profile.
* The weights are regenerated with the documented `weights --list` procedure, from first-attempt-green runs only. No spec is left on the default, and the planned spread stays within 15 s.
* The evidence names every run used.

## Comments

### Comment 1 — Matthew Orr — 2026-12-23T22:47:42.095Z

Evidence that headroom is thin again (2026-12-23). Slowest e2e leg per run, against the 25-minute job limit:

| Run | Commit | Slowest legs | Leg 8 |
| -- | -- | -- | -- |
| 51408157168 | cb5ad3115 | 12: 23 min, 13: 22 min | 17 min |
| 51434594615 | f4c9bf578 | 12: 23 min, 11: 22 min | 17 min |
| 51441193460 | 27279e81e (PR) | 3: 22 min, 1: 21 min | 20 min |
| 51446211893, attempt 1 | 33b8fb18a | 8: cancelled at 25 min, 140 of 141 passed, 0 failed | over 25 min |
| 51446211893, attempt 2 | 33b8fb18a | 8: 24 min | 24 min |

The slowest leg moves between runs while most legs finish in 15 to 18 minutes, so runner speed probably plays a part as well as the weights. I have not compared runner types. A leg over the limit fails `ci-complete` and blocks every merge.

### Comment 2 — Matthew Orr — 2026-12-24T04:51:57.804Z

The slowest e2e leg is now reaching the 25-minute limit. `e2e (8)` was the slowest leg in each of these three main runs:

* 4d3988e12 (run 51477269331): 24 min
* 240cfaa84 (run 51489294973): 24 min
* 649078483 (run 51508782710): cancelled at 25 min with 138 of its 145 tests passed and no failure in the log. The leg was rerun once.

In that last run the next slowest leg took 21 minutes, so rebalancing has some room to help.
