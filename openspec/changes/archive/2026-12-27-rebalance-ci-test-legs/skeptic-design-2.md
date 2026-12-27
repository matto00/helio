## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)
- Reviewed at HEAD 19936da84d28a37415ca90b67a0a80dc6b58e832; artifacts are uncommitted in the change directory.
- Prior reports: `prior-reports.sh` printed `READY count=1`. I read skeptic-design-1.md in full.
- Backend numbers: re-ran `judge.py` on the raw data; the output is byte-identical to `backend-judge.txt`, and every row of
  the design's table matches it. All 35 runs really used today's table (I recomputed each run's five groups from its
  junit files: 5 of 5 equal in all 35).
- The replay double-counts: pull request runs that already ran some of the new suites are scaled up for them again. I
  replaced the denominator by the suites each group actually ran. The effect is small (835 instead of 837 s, 14 of 35 over 700
  either way), so the method is acceptable.
- The newest table run (52023564505) is commit 3e0b46921. The only later commit in this tree is a frontend dependency bump, so
  the eight runs cover every backend suite here.
- "The open pull requests": compared the 58 suites with the test files on the open branches. HEL-2271 is missing (Change
  Request 1).
- e2e figures (six specs, hold-out 1675 / 1676 / 1690, default about 94 s) match `e2e-tables.txt`; D7's figures match
  `sim-5-backend.txt` and the `escalation.raised` event.
- D4: the e2e legs get root `node_modules` from the `e2e-setup` action, so `js-yaml` is available to `run`. The nearest-rank
  rule in D3 is the one `judge.py` uses.
- `openspec validate rebalance-ci-test-legs --strict`: valid.

### Stated selection criterion
"even groups in measured seconds, a safe guess for new tests, one place to change the leg count."

### Prior change requests
- skeptic-design-1.md #1: "design.md Context, "Backend": the table and the two conclusions under it are not supported."
  - 1a "is one reading of an estimate that moves by up to 100 s per group with the averaging choice and had not converged"
    — RESOLVED. The fit is withdrawn; the split is judged by plain means of 27 runs that built no table (re-run, identical).
  - 1b "Put the measured counts first and either calibrate the model until it reproduces them or drop the odds, for the
    fresh five-group and six-group rows too" — RESOLVED. Measured counts lead (0 of 8, 2 of 27), and the replay gives 2 of 35
    for today by construction.
  - 1c "judge a split on the same numbers it was packed with, and it is not the table that will ship" — RESOLVED for
    today's tree: the eight-run table is judged on other runs. (The "landed" rows give the new suites their judge values; that is
    unavoidable and worth 0.3%.)
  - 1d "Restate ... to match. ... Correct the numbers already given to the driver, and task 2.3's file" — RESOLVED in the
    artifacts: "today's groups are already nearly even, so a new table gains about 10 s", the old claim is withdrawn by name,
    and task 2.3 uses `judge.py`. I cannot see the message to the driver, so I do not certify it.
- skeptic-design-1.md #2: "design.md D7: compare 17 legs with 14, and say that the basis of the owner's choice changed."
  — RESOLVED. D7 states 1492 and 1586 s, the 1508 / 1494 premise, the replay (3428 / 3980, 15 slower, 4 faster) and the benefit.
- skeptic-design-1.md #3: "D5, tasks 3.x and 5.1, e2e delta: dropping commit 2 would lose the spec for code in commit 1."
  - Spec placement — RESOLVED. D5 puts the requirement with 14 legs in commit 1, and the delta reads that way today.
  - README wording — RESOLVED. D5: "The README says, without a number, that runs from before the current count need `--legs <n>`."
- skeptic-design-1.md #4: "backend-ci-test-execution delta, scenario "the heaviest leg has headroom"." — RESOLVED. The
  design has a "Headroom budget" paragraph and the delta has a pending-measurement note. Its "landed" figure is wrong; that is
  the new Change Request 1.

### Criterion drift
Unchanged: the same sentence as in round 1.

### Verdict: REFUTE

One defect. The design's method is right, but one of its inputs is incomplete, and correcting it reverses a conclusion the
owner is to decide from.

### Change Requests
1. **design.md Context (table rows 3 and 4, "What follows", "Headroom budget"), D3 and Risks: the "open pull requests landed"
   figures leave out HEL-2271 (PR #1596).** `fivers.mjs` keeps only runs whose five groups were green on attempt 1, and
   HEL-2271's run 51988566645 had group 3 fail on attempt 1 and pass on attempt 2. Its 15 suites (`WebhookSigned*`,
   `WebhookSigningSecret*`, `V173SigningSecretsNonSuperuserSpec` and others) measure 120 s, and its shared suites ran at 1.01
   of the judge's times, so the figures are comparable. With them, by the design's own replay:

   | Open pull requests landed, regenerated | Design          | With HEL-2271   |
   | -------------------------------------- | --------------- | --------------- |
   | New suites, seconds, share             | 58, 370 s, 7%   | 73, 490 s, 10%  |
   | 5 groups: judged seconds               | 1087 to 1097    | 1113 to 1124    |
   | 5 groups: median / max / over 700      | 694 / 837 / 14  | 707 / 857 / 19  |
   | 6 groups: judged seconds               | 907 to 915      | 926 to 939      |
   | 6 groups: median / max / over 700      | 582 / 708 / 2   | 592 / 716 / 2   |

   With my corrected denominator the five-group maximum is 854 s and the count is 20 of 35. So the statement "837 s, only 3 s
   under the limit" becomes about 855 s, over the 840 s limit in 1 of 35 replayed runs: CI would stop a green group. Script:
   `/home/matt/Development/helio/.concertino/runs/HEL-2263/evidence/scripts/skeptic2-judge.py`; junit files:
   `/home/matt/Development/helio/.concertino/scratch/HEL-2263/skep2/x/`.
   a. Add that run to the "landed" set (it is evidence for new suites only, so attempt 2 is fine), rerun, and correct the
      table, the "58 new suites add 370 s (7%)" and "average 6.4 s" sentences, the budget paragraph and the figures for the driver.
      Name the pull requests the "landed" rows cover.
   b. The budget paragraph requires the replayed slowest step to stay under 840 s, and D1 regenerates "once more right before
      the change is pushed", when those suites may be on main. Five groups would then miss the change's own budget. Say what
      happens in that case (for example: report it and do not push until the owner has settled the layout).

### Non-blocking notes
- The six-group rows give the sixth group each run's median step, not its own runner draw, so their maximum and count are
  slightly optimistic. One clause in the design is enough.
- HEL-2257, one of the six pull requests, has merged (9a5696e64). The tree at the next regeneration will include it.
- `premise-validation.md` still says eight specs have no row; the design's six is right.
