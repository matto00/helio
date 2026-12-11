## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD e7acd522a12a0f1c58f791158a48349b845ef7ae (change dir untracked). Scratch:
`/home/matt/Development/helio/.concertino/scratch/HEL-2074/skeptic-design-3/`. I treated the round 1 and 2 reports as
claims and re-derived everything below from the repo, `gh`, and round 2's raw scratch data.

### What I verified (with evidence)

- **Spawn guard:** `READY ambient=/home/matt/Development/helio branch=task/regenerate-e2e-shard-weights/HEL-2074`.
- **Round 2 CR1 (recalibrate D5) is addressed.** Goals and D5 now adopt option (a): a 22.5-min bar, the mean-based stop
  removed, one PR rerun in the 22.5-25 band, and remaining capacity raised as a follow-up and not a blocker. The
  rationale cites measured numbers.
  - I checked that no pre-PR trigger is certain to fire. I ran the real `partition()` from
    `scripts/e2e-shard/partition.mjs` over round 2's scratch `weights` output (`skeptic-design-2/est.tsv`; script
    `skeptic-design-3/lpt.mjs`). The 8 LPT leg loads came out as 1946-1950 s. With R = 1.97 and overhead 3.2-3.6 min,
    the predicted max leg is 19.7-20.1 min, below the 22.5 escalation line.
  - The PR CI bar is not certain to fire either. A balanced mean of about 20 min plus the observed ~3 min spread gives
    about 23 min at worst, and D5 sends that case to one rerun, not to a stop.
- **Run candidates are unchanged** (`gh run list --branch main --workflow ci.yml`):
  - 48741413898 (e7acd522a, attempt 2) is still in progress.
  - 48733750326, 48723777012, 48699523617, 48693336002 and 48683549612 are success.
  - 48654850657 was cancelled.
  - So D1's expected set and its fallback are right.
- **Round 2 non-blocking notes are folded in.** D3 now polls with bounded `gh run view` calls under C5. D5 fetches the
  attempt-2 artifact by id if the kept duplicate is the failed attempt. Task 2.4 places list.json in scratch. Task 1.1
  asks whether an undecodable kind is omitted.
- **A gap no earlier round raised: two binding `e2e-ci-sharding` requirements are not addressed.**
  - **"e2e shard balance is measured in CI"** (`openspec/specs/e2e-ci-sharding/spec.md:63-85`) applies here. It says
    "A change to e2e shard assignment SHALL report, from at least five sequential CI runs ... each leg's median and
    maximum duration ... before and after ... and the leg imbalance". A weight regeneration changes the assignment.
    The repo's own precedent says so in so many words: `archive/2026-11-18-rebalance-e2e-shard-weights/design.md:39`
    reads "A weight regeneration is a change to shard assignment, so that requirement applies." That change's design
    gate REFUTEd it for leaving this out (`skeptic-design-1.md:39-49` in that archive).
  - This design instead says "the weighting and partition requirements in `e2e-ci-sharding` are unchanged"
    (proposal.md). It plans one PR CI sample plus at most one rerun, with no per-leg median/max table and no
    imbalance figure, and it does not say the requirement is out of scope or unmet.
  - **"e2e CI legs keep headroom under the job timeout"** (`spec.md:87-111`) is a SHALL: the slowest leg must be at
    most 20 min across 5 consecutive green main runs. It is unmet on main today. Round 2's measured max leg per run
    was 22.8, 24.9, 24.8, 23.3 and 19.7 min (`skeptic-design-2/jobs-*.tsv`). The design's own estimate says a
    regeneration cannot bring the max below about 20 min.
  - D5's 22.5-min bar is therefore a ticket-AC bar ("well under 25") that knowingly sits above a binding 20-min
    requirement. The design never names that requirement. The "remaining capacity" follow-up is framed as a
    nice-to-have, not as the spec's own "A leg slower than 20 minutes → reported as not met ... leg count or per-leg
    cost is revisited" scenario.
  - Without this, the PR could read as compliant with `e2e-ci-sharding` when it is not.

### Verdict: REFUTE

The round 2 change request is genuinely fixed, and the plan is otherwise sound and executable. The remaining defect is
a spec divergence that is cheap to fix now: the design must account for the two `e2e-ci-sharding` requirements this
change triggers or leaves unmet. It can do that by committing to them or by disclosing the gap explicitly. It must not
stay silent. None of this requires more execution work than the owner's urgency allows. Disclosure is an acceptable
resolution.

### Change Requests

1. **Account for "e2e shard balance is measured in CI" (spec.md:63-85) in design.md (a new decision or D5),
   proposal.md and tasks.md.** State that a weight regeneration is a change to shard assignment, so the requirement
   applies (cite the 2026-11-18 precedent). Then choose one of these:
   - (a) Commit Delivery to its format. That means a before set of counting main runs, at least 5 counting after runs,
     per-leg median and max of job wall and `Run e2e` step, and the imbalance figure. The after runs may be post-merge
     main runs collected in a Phase 4 watch, as the 2026-11-18 change did, so the PR is not blocked waiting for them.
   - (b) State in design.md and the PR which clauses are not met and why. For example: owner urgency ruling of
     2026-12-11; no count-based control set has existed since HEL-1361; the 15 s line was already accepted as unmet at
     HEL-1361.
   - Either way, add a task that produces it.
2. **Name "e2e CI legs keep headroom under the job timeout" (spec.md:87-111) in Goals/D5 and in the remaining-capacity
   follow-up.**
   - Say plainly that main currently does not meet its 20-min line. Give the measured max legs above, with run ids.
   - Say that the 22.5-min bar is this ticket's AC bar, not compliance with that requirement.
   - The Delivery follow-up escalation should report the requirement as not met, with the measured table, per the
     "A leg slower than 20 minutes" scenario, and point to leg count or per-leg cost as the lever. The timeout is not.
   - Adjust proposal.md's "requirements unchanged" sentence so it does not imply compliance.

### Non-blocking notes

- D5 adds "max measured overhead" to every leg. Per-leg overhead varies: in rerun attempts the rerun leg starts about
  27 min later (e.g. 48733750326 e2e (6)). When measuring overhead, use each attempt's own job start, not the run's.
- D2's 13-spec list matches `git diff --name-status e1b5d362b HEAD -- e2e` (round 2 verified it, and I did not
  re-derive it). If HEL-2029 merges before the final gate, the merge-from-main step in Risks covers it.
