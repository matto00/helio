## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at c150c80cd8b7e280230e60391283bfe1d7315e38 plus the untracked change directory.

### What I verified (with evidence)

- **Run list, fetched again with `gh run list`.** It matches `main-runs.tsv` for all 81 rows. Filtering it for attempt 1
  and `success` gives exactly the 44 runs in `green1.txt`. Each has 14 reports and 14 runner records on disk.
- **Set A is strictly consecutive.** Its five runs are neighbouring rows, after HEL-2125 and HEL-2040 merged.
- **The 25-minute count in design 2.** I read the attempt-1 jobs of the 15 skipped runs in the set B window from the API.
  The window has 28 runs, and 6 have an e2e leg cancelled at the limit: 50969486267 (8, 1511 s), 51272980800 (8, 1515 s),
  51296645290 (8, 1503 s), 51332245750 (5, 1508 s), 51446211893 (8, 1507 s) and 51508782710 (8, 1520 s). "6 of 28" is right,
  and the endpoint the design names returns the data it needs.
- **The documented `weights --list` command on the 44 runs.** Exit 0, 338 rows, empty stderr. Against `list.json`: 338
  specs discovered, 0 defaulted, 3 s planned spread. The other 14 of the 352 tracked specs are not discovered by the
  `dev` project that the shards run (quarantined, or `@prod-build` only), so they need no row.
- **Out-of-sample figures.** Re-running the planner's `oos.mjs` gives 1.106 to 1.121 (current), 1.031 to 1.062 (6 to 15
  newest) and 1.018 to 1.026 (all others), as decision 1 states.
- **CPU factors, by my own per-file-median method:** 7763 1.45, 8370C 1.45, 8573C 1.31, 9V74 1.18, 9V45 1.01. They agree with
  the design within about 0.02.
- **Decision 6 can be carried out from the data.** My own projection for set B's 36 legs on a 7763 gives an expected leg under
  1200 s from 17 legs, and a slowest leg of 1198 s at 18 legs and 1147 s at 19.
- **Spec fit.** Both the "before/after, five sequential runs" and the "leg slower than 20 minutes" clauses of
  `e2e-ci-sharding` are covered by decisions 2, 6 and 7. No contract delta is needed, and scope stays data and evidence only.

### Stated selection criterion

"A leg draws one CPU per run, so a per-run sample of a file carries up to 1.44x of runner speed. More
runs average that out. Checked out of sample at planning: with the scoring runs held out of the weights (the CPU factors were
fitted on all 13 newest runs, the held-out ones included, a small effect), and the load of each planned leg computed
from CPU-corrected spec times, the heaviest leg over the mean leg is 1.106 to 1.121 for the current
table, 1.031 to 1.062 for weights from the 6 to 15 newest other runs, and 1.018 to 1.026 for weights from all other
runs."

### Prior change requests

- skeptic-design-1.md #1: "**Set B silently leaves out the runs that hit the 25-minute limit (design 2, tasks 1.2 and 2.4).**
  [...] Require that `profile.md`:", with these arguments:
  - "gives, for each skipped run in the set B window, attempt 1's reason, its slowest e2e leg and that leg's job time;" —
    RESOLVED (decision 2: "for each skipped run in the set B window, attempt 1's result and reason, its slowest e2e leg and
    that leg's job time"; task 1.2)
  - "states how many runs in the window hit the limit, beside the set B tables;" — RESOLVED (decision 2: "beside the set B
    tables the number of runs in the window that hit the limit (6 of 28 by the design gate's count, to be derived again)";
    count reproduced above)
  - "says that set B's maxima, and anything derived from them, are cut off at 1500 s." — RESOLVED (decision 2: "set B's
    maxima, and everything derived from them, are cut off at 1500 s"; task 1.2)
  - "These runs stay out of the medians and out of the weight set." — RESOLVED (decision 2: "The skipped runs stay out of the
    medians and out of the weight set.")
- skeptic-design-1.md #2: "**Decision 6 answers a different question from the proposal.** [...]", with these arguments:
  - "Require both figures per candidate leg count: the expected 7763 leg, and the slowest one (or the share over 1200 s) using
    the observed residual variation." — RESOLVED (decision 6 requires the expected leg, the slowest leg and the share)
  - "Name the leg count for each reading, and note that the residual is itself cut off by change request 1." — RESOLVED
    (decision 6: "names the leg count at which each of the two is under 1200 s, says that the variation is itself cut off at
    1500 s")
  - "The executor must derive these numbers itself, not copy mine." — RESOLVED (decision 6: "The executor derives these
    numbers from the data and does not copy them from a report")

### Criterion drift

Unchanged in substance: out-of-sample heaviest leg over mean leg, with the same figures. The only edit is the disclosure that
the CPU factors were fitted on all 13 newest runs. `refinement`.

### Verdict: CONFIRM

### Non-blocking notes

- The projection assumes an even split, but the new plan's heaviest leg is about 1.8 to 2.6% over the mean out of sample. At
  14 legs that adds about 20 to 30 s to the slowest 7763 leg (about 1475 s in my projection), which puts it at about 1500 s. When
  `profile.md` says whether 7763 legs are expected under the limit, give the slowest figure as well as the expected one, and
  use the new plan's own leg loads. Do not write that the limit is safe.
- The 18-leg slowest value sits on the line (1198 s in this round's calculation, 1202 s in round 1's). Report it as
  marginal, not as a pass.
