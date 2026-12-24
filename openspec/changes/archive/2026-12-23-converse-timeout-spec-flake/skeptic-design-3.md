## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: HEAD a239364d3 plus the uncommitted edits to `design.md` and `tasks.md`. No sbt run; I read the code, the
committed evidence and the raw logs in `.concertino/scratch/HEL-2251/`.

The rescale is an acceptable remedy and its values are consistent. Two things in the plan are not: one planned proof
cannot come out as written, and the reason given for the raise contradicts the design's own measurement section.

### What I verified (with evidence)

- **The thin margin is real.** `margin-cpu0-2.log`: ex1 converse sentAt 1798062467083, raise at 1798062468590 (1507 ms),
  elapsed 5654 ms (1654 ms overhead). The other 15 runs: at most 704 and 822 ms.
- **Spacing alone cannot fix it.** `withRequestTimeout` (`AssistantConversationRoutes.scala:300`) is inside the guard and
  default-model lookup, so the part before it runs under the Pekko default. 1507 of the 1654 ms is that part.
- **More priming would not obviously help.** ex2's quick converse, sent after ex1, still shows up to 837 / 656 ms.
- **Arithmetic.** New allowances are 4 s before the raise and 10 - 6 = 4 s after the model delay. 1507 and 1654 are both
  under half.
- **Every dependent value in the spec is covered**, against `ConverseRequestTimeoutSpec.scala`:
  - ex1 (l.83): 4 < 6 < 10. With the raise removed it is cut at 4 s, 2 s before the reply, so it still goes red.
  - ex2 and ex3 (l.102, l.125): 12 s model, 2 s past the timeout, as before. With the raise removed, Pekko's plain-text
    503 at 4 s fails the body check, and ex2's lower bound of 9500 ms too.
  - ex2 bounds (l.112): -500 / +2000 ms around the timeout, as before.
  - ex4 (l.138, l.144): 8 s model, bounds -500 / +1500 ms around the default, as before. A raise leaking to `/ask`
    (10 s) gives a 200 at 8 s, so it still goes red.
  - Fixed values still fit: idle-timeout 30 s, client awaits 30 s, `awaitLanded` 20 polls (it needs about 2), setup
    timeout 20 s. The added time is 2 + 4 + 4 + 2 = 12 s, as stated.
- **The setup-binding mutation will not go red after the rescale.** The first create, uncut, at CPU set `0` with two
  forks, in the 16 margin runs: 2454, 2506, 2549, 2616, 2725, 2728, 2891, 2950, 2960, 2962, 2994, 2996, 3045, 3103, 3282,
  3360 ms. The highest in the probe runs is 3381 ms. All are under 4000 ms.

### Verdict: REFUTE

### Change Requests

1. **Task 4.4 (and Decision 4's second mutation) asks for a red that the rescaled spec will not give.** 4.4 says to
   repeat 4.3, "setup sent back to the 2 s binding is red again under the 2.1 reproduction". After the rescale that
   binding has a 4 s timeout, and all 16 measured cold creates (2454-3360 ms) finish inside it. The expected result is
   5 of 5 GREEN. The executor would then either report a failed proof or be pushed to starve the machine further until it
   is red. Rewrite Decision 4 and tasks 4.3/4.4 to say:
   - the existing 5-of-5 red (`mutation-setup-2s-run1.txt`, at a239364d3) is the evidence that the setup binding fixes
     the CI failure at the original 2 s scale, and is labelled with that commit and scale;
   - on the final code, the setup-to-default-binding mutation is judged by C2, not by red: record the create's elapsed
     time in each run; the expected result is that it uses more than half of the 4 s allowance. Say plainly that the
     suite is expected to stay green, so no committed test turns red if a later edit drops the setup binding;
   - the raise-removed mutation is repeated as a real red (ex1 503 on the converse at about 4 s).
2. **The justification for the raise claims an attribution that the design says it does not have.** Decision 3 (l.88-89):
   "That time goes to request handling on a starved core." Fix-and-margin section (l.170-171): "the spike run has no
   receipt log, so where its time went is unknown." The ticket allows a raised timeout only if a probe proves the time is
   legitimately needed and the change says where it goes, and this one spike is the only reading that breaks the rule. In
   the raw log the neighbour fork kept completing examples at its usual pace during the spike, so "the core was starved"
   is not shown for that window either. Required:
   - correct l.88-89 to what is known: 1507 of the 1654 ms fell before the raise; its split is unknown;
   - in task 3.4, make all 16 re-measurement runs log, for each converse, server receipt, the end of the tier and
     default-model lookups, the raise, GC pauses, and process CPU time at receipt and at the raise. That separates CPU
     work, waiting for a CPU, GC and a database wait. Temporary probes, never committed;
   - state the decision rule: if a prefix over 1000 ms recurs, attribute it from those fields before the raise is
     called justified, and stop and escalate if it is a wait inside a production path (H5); if none recurs, record
     "not reproduced, cause unknown", justify the 4 s from the measured ordinary cost plus the one unexplained reading,
     and do not call it proven;
   - state what happens if a margin is still short after the rescale: stop and escalate, no further scaling.

### Non-blocking notes

- 3.4 should also name the text that goes stale: class doc l.19-21, binding docs l.29 and l.32-33, `primeConverse` doc
  l.47-49 ("2 s between the 4 s model delay", "6 s timeout"), ex4's title l.135 ("2 s Pekko default"), and the "2 s
  binding" wording in the design's tables.
- `margins.py` and `server-side.py` hard-code the floors 4000 / 6000 ms and `/ask`'s 2000 ms. Update them before the
  re-measurement, or the new table will be wrong by 2 to 4 s per row.
- The suite weight (`backend/project/test-suite-weights.tsv`, 22.171 s) will be about 12 s low until its next
  regeneration. Leaving it alone matches the stated non-goal; say so in the PR.
- ex4's title could avoid the number altogether ("still end at the Pekko default"), so it cannot go stale again.
