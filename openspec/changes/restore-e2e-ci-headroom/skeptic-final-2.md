## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed head: `f23c7331e136f3e54b88aaf2b8bf58af04b415fe` (PR #1429 `headRefOid` is the same SHA). I resolved the
review base live with `resolve-review-base.sh`: `f9aafc47f890c1d615fb92e3d31f62ce626b7114`. Scratch for this review is
`.concertino/scratch/HEL-2087/skeptic2/`.

### What I verified (with evidence)

- **Round-1 CR 1 (6975P-C counts): fixed and true.** I recounted per class from raw `scratch/HEL-2087/legs.tsv`
  (264 rows) with awk. The 6975P-C has 123 legs: 121 success, 2 failure, 0 cancelled. The 2 failures are
  48741413898/1/6 and 48723777012/1/6, both 1017 s. 2 of the 121 success legs are over 1200 s. These match
  `measurements.md:12`. Every other row of the BEFORE table also matches the recount:
  - share, success/failure/cancelled, mean/max in minutes, and the over-20-min counts;
  - the 7763 row is 46 legs: 35 success, 1 failure, 10 cancelled;
  - the 8370C row is 5 legs: 4 success, 1 cancelled;
  - mean suite (success legs) and mean setup.

  I also recounted 33 run-attempts, 27 of them with at least one 7763 leg, which matches the document.
- **Round-1 CR 2 (before seconds): fixed and true.** I recomputed mean/max in seconds over success legs. Every class
  matches the document:

  | CPU class | before mean / max (s) |
  |---|---|
  | 7763 | 1364.1 / 1495 |
  | 6975P-C | 1011.9 / 1218 |
  | 9V74 | 1186.1 / 1443 |
  | 8573C | 1238.9 / 1354 |
  | 6973P-C | 1101.6 / 1170 |
  | 9V45 | 990.9 / 1151 |
  | 8370C | 1362.8 / 1477 |

  The corrected figures are now used consistently in every place:
  - both per-class tables in `measurements.md`;
  - the "1364 s to 1113 s (-18%)" sentence (1113/1364 = -18.4%);
  - the spec delta's delivery note;
  - the PR #1429 body table.

  A grep of the change dir for the old figures (1362, 1014, 1494, 1188, 1446, 1236, 1356, 1104, 990, 1152, 1476),
  excluding the two prior gate reports, returns zero hits.
- **Owner rulings.** I read `.concertino/runs/HEL-2087/events.jsonl` directly:
  - line 6 is `escalation.answered` `answer: legs-12`, `answer_source: human`;
  - line 20 is `answer: accept`, escalation_id `HEL-2087-1797036005442-7d44c3`, `answer_source: human`.
- **Code diff** (`git diff f9aafc47f...HEAD`, outside `openspec/`). Six files changed:
  - `ci.yml`: the e2e matrix is `[1..12]`, `max-parallel: 12`, and `timeout-minutes: 25` is unchanged;
  - `scripts/e2e-shard/reports.mjs`: `DEFAULT_E2E_LEGS = 12`;
  - `e2e/shard-weights.tsv`;
  - comments in `playwright.config.ts`, `e2e/README.md` and `MISTAKES.md`.

  No spec, support file or frontend/frontend-jest job was touched.
- **Guard.** `npm run check:e2e-shard:selftest` ran fresh, exit 0, with "28 e2e-shard selftest cases passed".
- **After set** (the 60 rows of `after-cpu.tsv`, whose walls round 1 confirmed one-for-one against the API). I
  recomputed the per-class table, and it matches `measurements.md`, the spec note and the PR body:

  | CPU class | legs (share) | mean (s) | max (s) | over 1200 s |
  |---|---|---|---|---|
  | 7763 | 12 (20%) | 1113 | 1271 | 3 |
  | 6975P-C | 27 (45%) | 813 | 870 | 0 |
  | 9V74 | 8 (13%) | 933 | 1046 | 0 |
  | 8573C | 5 (8%) | 946 | 986 | 0 |
  | 6973P-C | 4 (7%) | 909 | 1030 | 0 |
  | 9V45 | 4 (7%) | 775 | 810 | 0 |

  All 60 legs are success.
  - Leg 1 ran on a 7763 in 3 of 5 attempts (1271, 1203, 1245 s). On the 9V45 it took 810 s and on the 6973P-C 1030 s,
    so the overrun is the runner class, not the partition alone.
  - The interim 2-attempt 7763 mean is (1271+1009+1041+1203)/4 = 1131, which matches.
- **Imbalance figures, which round 1 did not check.**
  - Before: `imb.awk` over `legs.tsv` gives 24 of 33 counting attempts and 907 - 878.0 = 29.0 s, which matches.
  - After: the per-leg medians of the test step over `after-cpu.tsv` give 1001 - 701.8 = 299.2 s, which matches. The
    per-leg medians match the D5a table.
  - The 15 s clause is stated as NOT met.
- **Main-branch context claim, which round 1 did not check.** Run 48907675935 has head 3dda7b08b. For attempt 1 I
  fetched the jobs and the runner identity artifacts by immutable artifact id, because the attempt-2 rerun replaced the
  by-name artifacts, which now show different CPUs:
  - `e2e (3)` was cancelled at 1520 s. Artifact 16587444602 shows an 8370C.
  - `e2e (1)` failed at 1049 s. Artifact 16587333817 shows a 6975P-C.
  - `e2e (7)` ran 1422 s on an 8370C, and `e2e (6)` ran 1410 s on an 8573C.

  All of these match the document.
- **Leg-factor explanation.** The weights cited for leg 1's largest files match `e2e/shard-weights.tsv`
  (`hel2029-backgrounds-pinned` 278, `hel1668-schema-panel-copy` 141, `hel1632-live-output-server-step-and-screenshots`
  119).
- **AC trace (as modified by the rulings).**
  - AC1: before (264 legs) and after (60 legs) are both reported per CPU class, the slowest class is named, and the
    unobserved 8370C is called out as not observed.
  - AC2: the change goes to 12 legs, and before/after tables are given for every class.
  - AC3: NOT met on the EPYC 7763, which is stated plainly with the per-class table in `measurements.md`, the spec
    delta's delivery note and the PR #1429 body. That is exactly what the `accept` ruling requires.

  The spec delta also keeps the "naming the CPU model and leg factor" duty (1.36x, 7763).

### Verdict: CONFIRM

Both round-1 change requests are fixed. Every figure I recomputed from raw data or the GitHub API is true as stated.

### Non-blocking notes

- In the BEFORE table, the "mean setup" column for the 7763 (161 s) is the mean over all 46 legs. The other columns
  are success-only, and the success-only setup mean is 159.6 s. For the other classes the two bases round to the same
  value. The column is not load-bearing.
- CI on `f23c7331e` (run 48923433378) was `queued` when I checked. `ci-complete` on this head still has to go green
  before merge.
