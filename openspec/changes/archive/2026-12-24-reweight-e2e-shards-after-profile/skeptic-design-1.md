## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at c150c80cd8b7e280230e60391283bfe1d7315e38 plus the untracked change directory.

### What I verified (with evidence)

- **Run list.** `gh run list` (100 newest main push runs) matches `main-runs.tsv` for all 81 rows since 49346372660. The
  44 runs are attempt 1 and `success`. Each has 14 test reports and 14 runner records, and every e2e job in the 44
  `jobs.json` files is `run_attempt` 1 and `success`, with no flaky or unexpected result.
- **Set A is strictly consecutive.** 49392493064 to 49457140179 are neighbouring rows in the full list.
- **Ticket start conditions.** HEL-2040 (8480421cd) and HEL-2125 (77b392666) both merged before set A starts.
- **The documented command works on the 44 runs.** Exit 0, empty stderr (no moves, no drops). The new table leaves 0 specs
  defaulted and plans a 3 s spread. The current table leaves 53 defaulted.
- **CPU factors reproduced** with a different calculation (ratio of per-file medians): 7763 1.45, 8370C 1.45, 8573C 1.31,
  9V74 1.18, 9V45 1.01. The design says 1.44, 1.44, 1.29, 1.16, 1.01.
- **Set B 7763 legs.** 36 legs, 1203 to 1499 s, mean 1347 s, all over 1200 s. As stated.
- **Out-of-sample figures.** They match the design: old 1.106 to 1.121, 6 to 15 newest 1.031 to 1.062, all others
  1.018 to 1.026. The choice of 44 runs is justified.
- **Proposal figures.** 53 specs, 3051 s, `hel2043-patch-proposal-card` 226 s, weighted specs 18461 to 20873 s (+13%).
- **Mixed old and new timings (decision 4).** With the 44-run table the largest gap against recent CPU-corrected times is
  about 37 s (`hel2103-gradient-error-banner`). Disclosing it is enough.
- **Artifact retention** is 14 days in `ci.yml`. As stated.
- **Scope** is data and evidence only. `skip_specs: true` is right. The missing after sample of this change is declared, as
  HEL-2131 did.

### Stated selection criterion

"A leg draws one CPU per run, so a per-run sample of a file carries up to 1.44x of runner speed. More runs average that
out. Checked out of sample at planning: with the scoring runs held out, and the load of each planned leg computed from
CPU-corrected spec times, the heaviest leg over the mean leg is 1.106 to 1.121 for the current table, 1.031 to 1.062 for
weights from the 6 to 15 newest other runs, and 1.018 to 1.026 for weights from all other runs."

### Verdict: REFUTE

The regeneration half (decisions 1, 3, 4, 5, 8) is sound. The profile and the 20-minute answer (decisions 2 and 6) would
understate the problem in two ways, and that answer goes to the owner for a decision that costs CI minutes.

### Change Requests

1. **Set B silently leaves out the runs that hit the 25-minute limit (design 2, tasks 1.2 and 2.4).** Counting runs only is
   right for the medians, but it cuts off the tail this ticket is about. I read attempt 1 of the skipped runs from the API.
   Between 50933026154 and 51569284925 there are 28 main runs, and **6 of them had an e2e leg cancelled at the limit**:

   | Run | Leg | Job s |
   | -- | -- | -- |
   | 50969486267 | 8 | 1511 |
   | 51272980800 | 8 | 1515 |
   | 51296645290 | 8 | 1503 |
   | 51332245750 | 5 | 1508 |
   | 51446211893 (attempt 1) | 8 | 1507 |
   | 51508782710 (attempt 1) | 8 | 1520 |

   So set B's maximum of 1499 s is a survivor's maximum. The design says only that skipped runs are "listed", and names no
   bias. Require that `profile.md`:
   - gives, for each skipped run in the set B window, attempt 1's reason, its slowest e2e leg and that leg's job time;
   - states how many runs in the window hit the limit, beside the set B tables;
   - says that set B's maxima, and anything derived from them, are cut off at 1500 s.

   These runs stay out of the medians and out of the weight set.

2. **Decision 6 answers a different question from the proposal.** The proposal promises "what else would be needed to keep
   the slowest leg under 20 minutes". Decision 6 derives "the leg count at which a 7763 leg would be *expected* under
   1200 s", which is the mean 7763 leg. The two give different leg counts. My calculation applies the observed
   7763 leg-to-leg variation in set B (0.94x to 1.11x of predicted) to a perfectly even split, with the per-leg overhead
   kept at about 227 s:

   | Legs | 7763 mean s | 7763 max s | 7763 legs over 1200 s |
   | -- | -- | -- | -- |
   | 14 | 1357 | 1480 | 36 of 36 |
   | 16 | 1216 | 1324 | 23 of 36 |
   | 17 | 1158 | 1259 | 4 of 36 |
   | 18 | 1106 | 1202 | 1 of 36 |
   | 19 | 1060 | 1151 | 0 of 36 |

   As designed, the report would tell the owner 17 legs, and about 1 in 9 legs on a 7763 would still pass 20 minutes. Require
   both figures per candidate leg count: the expected 7763 leg, and the slowest one (or the share over 1200 s) using the
   observed residual variation. Name the leg count for each reading, and note that the residual is itself cut off by change
   request 1. The executor must derive these numbers itself, not copy mine.

### Non-blocking notes

- The same table shows what the reweight alone buys at 14 legs: 7763 legs stay over 1200 s but should fall back under the
  1500 s limit (about 1480 s at worst, on cut-off data). State this plainly in `profile.md` and the PR, so nobody reads
  the change as meeting the 20-minute line.
- The held-out scores use CPU factors fitted on all 13 newest runs, the held-out ones included. The effect is small, but
  "with the scoring runs held out" should say so.
- The constraints forbid redirecting output into the change directory. Write to scratch, then `cp`, for `plan-*.txt`,
  `weights-stderr.txt`, `selftest.txt` and the table. Pass `DEV_PORT` to `playwright --list` and `plan`.
- `hel2235-edit-source-row-cap-notice` and `hel568-s3-source` have 2 samples each. Task 2.4 already covers them.
