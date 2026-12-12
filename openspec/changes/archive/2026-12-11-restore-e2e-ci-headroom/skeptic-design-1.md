## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: a599a03f36cdb33d48123d53dce8887e3db6c7c9 (worktree HEAD; the change dir is untracked planning output).

### What I verified (with evidence)

- **Owner ruling.** `.concertino/runs/HEL-2087/events.jsonl` line 6: `escalation.answered`, `answer: legs-12`,
  `answer_source: human`, `resolution_channel: chat`, escalation_id `HEL-2087-1797028530860-f2f2d7`. That matches the
  `escalation.raised` on line 4, whose options were legs-10/11/12/14/halt. Note: an `escalation.timeout` (line 5) came
  before the answer, and the `role` field on the answer is `orchestrator`. The human source is recorded, but only as the
  orchestrator's own attestation. I accept it as the run's record of the ruling.
- **Planning measurement re-derived from `legs.tsv`** (264 legs, 33 run-attempts):
  - Per-class shares match: 7763 17%, 6975P-C 47%, 9V74 22%.
  - Mean green job matches: 7763 22.7 min, 6975P-C 16.9 min.
  - The rest also match: 10 of 11 cancellations on 7763 (1 on 8370C), and 27 of 33 run-attempts with a 7763 leg.
  - **Mismatch:** 7763 has **35** successful legs, 34 of them over 20 min, plus 1 `failure` leg (run 48611642899
    leg 7, 1371 s). The planning table, the proposal and the design all say "34 of 36 green legs" (see CR3).
  - 6975P-C has 2 `failure` legs (48741413898 and 48723777012, both leg 6, 1017 s). The table's "cancelled 0" is
    correct; failures are not counted.
- **The projection arithmetic checks.** The 8-leg suite is 14.0 min. At 12 legs that is 14.0 x 8/12 = 9.33 min. Times
  1.39 or 1.5, times 1.1 for the slowest leg, plus 3.3 min overhead gives 17.6 / 18.7 min. It is correctly labelled a
  projection.
- **Repo claims in design D1/D2 checked against a599a03f3:**
  - `ci.yml` is 1007 lines. In the `e2e` job, `max-parallel: 8` and `shard: [1..8]` are at about lines 699-701, and
    the comments at about 683-692 state the count.
  - `reports.mjs:8` has `DEFAULT_E2E_LEGS = 8`, with `EXPECTED_SHARD_REPORTS` derived from it.
  - `report-cases.mjs:75-91` asserts that the matrix length, `max-parallel` and `EXPECTED_SHARD_REPORTS` all equal the
    constant. Both red mutations in D2 are therefore failable.
  - `.husky/pre-commit:34` runs `npm run check:e2e-shard:selftest`. So the 12/12/8 commit in task 1.4 will be refused,
    and the plan already allows for that.
  - `playwright.config.ts:187`, `e2e/README.md:142/144/148` and `MISTAKES.md:211` are the count sites.
  - My own `git grep` for 8-leg phrasings found no site outside D1's list.
  - `e2e-shard.mjs` supports `plan [<count>]` and `weights [--legs <n>] [--list ...]`. `e2e-profile.mjs json` exists.
- **The spec delta is faithful.** It reproduces the live "e2e CI legs keep headroom" requirement and its three
  scenarios, and adds the ruling plus the per-CPU-class reporting. Nothing is dropped.
- **Scope.** The plan touches no `frontend`/`frontend-jest` job and does not raise the timeout. Test cuts are gated on
  preserved intent. All three ticket ACs are mapped to tasks 5.1-5.3, 2.x and 4.x.
- **Precedent check:** `openspec/changes/archive/2026-12-11-reweight-e2e-shards-new-specs/skeptic-design-3.md`. There,
  HEL-2074 was refuted for not covering the shard-balance requirement. That is the basis for CR1.

### Verdict: REFUTE

### Change Requests

1. **The "e2e shard balance is measured in CI" requirement applies, and the design only half-addresses it.** That
   requirement is in `openspec/specs/e2e-ci-sharding/spec.md` at about lines 62-86. This change alters shard
   assignment in two ways: 8 to 12 legs, and a regenerated weight table. The requirement says such a change SHALL
   report, from at least 5 sequential runs, each leg's median and maximum before and after, for both the whole leg and
   the test step, plus the leg imbalance. It also requires the after imbalance to be at most 15 s and lower than both
   the 25-run before imbalance and a same-window control.

   D5 reports only "the imbalance against the 15 s line". It has no per-leg median/max tables for the whole leg and
   the `Run e2e` step, before and after. It has no 25-run before imbalance (the 25 main runs are already in
   `legs.tsv`), and it does not mention the control clause.

   Revise D5 and tasks 5.1/5.2 so that:
   - (a) the per-leg median/max tables (whole leg and test step) and the before and after imbalance are produced;
   - (b) each clause that cannot be met or measured is named with its reason, as HEL-2074 did in `design.md:73-78`.
     For example: no count-based control has existed since HEL-1361; the 15 s line was accepted as unmet at HEL-1361;
     before (8 legs) and after (12 legs) imbalances are not like-for-like.

   Add a matching line to the spec delta or the PR, so the gap is explicit rather than silent.

2. **The plan does not say what happens when AC3 is missed or cannot be observed.** D5 says a leg over 20 min "is
   reported as not met" and that a missing slowest class is "stated as a projection". Neither says whether the change
   then proceeds to delivery. Ticket AC3 ("on the slowest runner class seen, the slowest leg is at or under the
   headroom line") would then be unmet or unverified. Any further leg-count change is an owner decision, so the
   executor and evaluator must not resolve this alone.

   Add a decision to D5 and task 5.3 covering these cases:
   - **A counting after-run has a leg over 20 min on any CPU class.** First try the D4 intent-preserving cuts if any
     remain. If the leg is still over 20 min, the orchestrator raises an escalation with the measured per-class table:
     more legs, accept, or halt. It does not deliver with "reported as not met".
   - **No after leg ran on the slowest before-class (EPYC 7763 or 8370C).** State whether that is acceptable for
     delivery, with the post-merge main watch as the confirming measurement, or whether it also escalates. Either
     answer is acceptable if it is written down. Leaving it open is not.

   The evaluator needs a checkable acceptance signal for AC3.

3. **Correct the 7763 green-leg count.** `legs.tsv` has 35 successful 7763 legs, 34 of them over 20 min, plus one
   `failure` leg (run 48611642899 leg 7, 1371 s). The text says "34 of their 36 green legs" in `proposal.md` (Why) and
   `design.md` (Context), and the planning table says the same. Fix it in proposal.md and design.md. Make sure
   `measurements.md` (task 5.1) counts success, failure and cancelled legs separately per class, so the spec's
   "legs over 20 minutes per model" figure has an unambiguous denominator.

### Non-blocking notes

- D5 counts whole-run reruns of one PR head as separate "counting CI runs". That follows the HEL-1772 precedent
  (three attempts of one run), but the spec says "sequential CI runs". Say in `measurements.md` that the after set is
  made of attempts of one or more runs, and give the run id and attempt for each.
- D5's empty-diff check (`git diff --stat <measured commit> HEAD -- . ':!openspec'`) will not be empty after the
  required "merge main before the final gate" if main moved in the meantime. The fallback ("the PR states which tree
  was measured") covers this. A sturdier check is that the measured commit's diff against its merge-base equals
  HEAD's diff against its merge-base, outside `openspec/`.
- D3: say whether each of the 5 chosen runs contains the HEL-2029/2048/2035 specs. If a run predates one of them, that
  spec's median comes from fewer runs.
