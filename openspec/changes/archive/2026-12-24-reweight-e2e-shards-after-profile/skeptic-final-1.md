## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `bf85e7681d4ac161c4e4ae6b11ed0aa7a1a60a7d` against live base
`c150c80cd8b7e280230e60391283bfe1d7315e38` (`origin/main` had nothing newer at review time). The diff is
`e2e/shard-weights.tsv` and files in the change directory, nothing else. No UI, so no servers or screenshots.

### What I verified (with evidence)

My scripts and output are in the main checkout's `.concertino/scratch/HEL-2152/final1/`. The Python scripts read the raw
reports, `jobs.json` and `identity.txt` files directly and share no code with the executor's or the evaluator's.

**Acceptance criteria**

| AC | evidence | result |
| -- | -- | -- |
| After-profile of HEL-2131's weights over at least 5 first-attempt-green main runs, against the before-profile | Per-leg job median and maximum for sets A and B recomputed: same in all 14 legs of both sets. Measured imbalance 204 (A) and 108 (B): same. The before columns match the archived HEL-2131 `profile.md` | met |
| Regenerated with `weights --list`, first-attempt-green runs only | Fresh `gh run list`: 80 main push runs from 1a3c8c17a, 44 with attempt 1 and success, the same 44 ids. Fresh `playwright --list` and `weights --list` over them: exit 0, stderr 0 bytes, byte-identical to the committed table | met |
| No spec on the default, planned spread at most 15 s | Fresh `plan 14`: exit 0, 1650 to 1653 s (3 s), no `defaulted` line, byte-identical to `plan-after.txt` | met on this tree |
| Evidence names every run used | All 44 ids are in `evidence.md`; the 36 others are listed with a reason | met |

`node scripts/e2e-shard.selftest.mjs`: 28 cases passed.

**The two checks the evaluator did not make**

1. *Edited only through an import.* Own import walker (static, dynamic and `require`) over `git log -M --name-status`
   1a3c8c17a..c150c80cd: 338 discovered, 36 edited directly, **296 only through an import**, 6 not edited. The set of
   332 rows, the direct/support label and the last-edit commit match `edited-specs.md` in every row. Sample counts,
   samples with the edit, weights and medians also match in all 332 rows. Median absolute gap 0.97 s, largest +17.8 s
   (`hel1665-home-phone-stability-dark-dashboards-first`), 2 gaps of 15 s or more.
2. *Does splitting the slowest spec help?* Own planner and own load model, run twice: with the profile's CPU factors and
   with factors I fitted another way (means instead of medians; 7763 = 1.46). With the profile's factors the heaviest leg
   goes 1557 to 1578 at 14 legs, 1293 to 1297 at 17, 1232 to 1234 at 18, 1176 to 1168 at 19 and 1123 to 1106 at 20: the
   published table within 3 s. The change is -15 to 12 s of 7763 step time (published: -16 to 12). My factors give -17
   to 10 s. I also halved the file with the largest weight, `hel2103-gradient-error-banner`: -12 to 8 s. The conclusion
   (no real gain) does not depend on the file or on the factors.

**The 20-minute answer**

- Projection for 14 to 20 legs: expected job, slowest job and legs over 1200 s come out within 1 s and the same counts
  with the published factors. With my factors, within 3 s and one leg different at 16 legs. The crossing points are the
  same: 17 legs for the expected 7763 leg, 19 for the slowest.
- Old plan's heaviest leg over the mean 1.111, new 1.015: same. Slowest 7763 job on it 1623 against 1502 to 1503: same.
- Held-out check with my factors: old table 1.103 to 1.130, all other runs 1.019 to 1.044. The gain is real out of
  sample, also on the 4 newest runs (1.130 to 1.025).
- `e2e (8)` in runs 50969486267, 51446211893 and 51508782710, attempt 1, re-read from the API: cancelled at 1511, 1507 and
  1520 s, as published.
- The profile says plainly that this change does not meet the 20-minute line, that the 1500 s limit is not safe at 14
  legs, that set B is cut off at 1500 s and that no main run with the new table exists yet. Leg count and time limit are
  untouched. That is the right scope and an honest result.

### Verdict: CONFIRM

Tasks 3.2 (merge from main, design 8) and 3.3 (PR CI sample) are still open by design. This verdict covers the commit
above only. A merge that adds a spec needs the plan checked again.

### Non-blocking notes

- `profile.md` calls 1.026 the "worst out-of-sample ratio". With my factors the 7-run hold-out gives 1.044. The sentence
  added after the evaluation (1.01 to 1.05, slowest case nearer 1550 s) already covers this, so use that range and not
  1.026 in the PR body.
- The PR body should repeat the "not met" statement and the 17 and 19 leg figures, and use 2991 s and 211 s from
  `evidence.md`, not the older estimates in `proposal.md`.
