## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: a599a03f36cdb33d48123d53dce8887e3db6c7c9 (worktree HEAD). The change dir is untracked planning output.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/restore-e2e-ci-headroom/HEL-2087`.
- **Owner ruling.** `.concertino/runs/HEL-2087/events.jsonl` has 8 lines:
  - Line 4 is `escalation.raised` with options `legs-10,legs-11,legs-12,legs-14,halt`.
  - Line 5 is `escalation.timeout`.
  - Line 6 is `escalation.answered`, with `answer: legs-12`, `answer_source: human`, `resolution_channel: chat`, and
    the same escalation_id `HEL-2087-1797028530860-f2f2d7`.
  - `answer.json` is `{"answer":"legs-12"}`.
  - `workflow-state.md` OWNER_RULINGS matches.
  - As in round 1, the human source is the orchestrator's own attestation. I accept it as the run's record.
- **CR3 (7763 count): addressed.** My recount of `legs.tsv` for 7763 legs gives success 35, failure 1, cancelled 10,
  and 34 success legs over 1200 s. proposal.md (Why) and design.md (Context) now say "34 of 35 green legs" and name
  the failed leg. D5 requires success, failure and cancelled to be counted separately, with "over 20 min" taken
  against success. The escalation context (events line 4) still says "34/36". That is a historical record and is not
  an artifact to fix.
- **CR1 (shard-balance requirement): addressed.** I read the live requirement at
  `openspec/specs/e2e-ci-sharding/spec.md:62-86`. New D5a and tasks 5.1/5.3 now deliver:
  - per-leg median/max tables for the whole leg and the test step, before (5 runs) and after;
  - the 5-run before imbalance, and the 25-run before imbalance with the number of qualifying runs;
  - the after imbalance.
  D5a also names the clauses not met or not like-for-like, with reasons: the count-based control (none since
  HEL-1361), the 15 s line (HEL-1361 precedent, which I confirmed in the spec's delivery note), and 8-leg vs 12-leg
  comparability. These go to measurements.md and the PR, which is one of the places CR1 allowed.
  The test step `Run e2e suite ...` exists at ci.yml:791. `legs.tsv` has a `step_s` column (header: run, attempt,
  leg, conclusion, job_s, step_s, cpu), so the before tables can be computed.
- **CR2 (AC3 outcome): addressed.** D5b, task 5.4 and promoted constraint C1 cover it:
  - A counting after leg over 1200 s is handled in order: remaining D4 cuts first, then the executor returns
    `ESCALATION`, and the orchestrator raises it to the owner with options more-legs, accept or halt. The change is
    never delivered as "reported as not met".
  - If no 7763/8370C leg is observed, delivery proceeds, stated as unobserved, with the 7763 figure labelled a
    projection and the main watch named as the confirming measurement.
  - The evaluator signal is concrete: per-attempt leg wall time and CPU in measurements.md, the maximum over the
    slowest observed class at or under 1200 s, and an explicit statement on 7763/8370C. This matches the literal AC3
    ("slowest runner class seen").
- **Spec delta is faithful.** I diffed it by reading against live lines 87-108. The requirement text is preserved,
  and the delta adds the 12-leg ruling and per-CPU-class reporting. All three original scenarios are kept, and one
  is added ("Leg times reported per CPU class"). Nothing is dropped.
- **Repo claims spot-checked.**
  - ci.yml `max-parallel: 8` is at line 699 and `shard: [1..8]` at line 701.
  - The other `shard:` matrices, at line 209 (`[1, 2, 3]`) and line 276 (`[0..3]`), belong to other jobs. D1's grep
    must not touch them. The plan scopes edits to the `e2e` job, and they do not match the listed patterns.
  - D1-D4 are otherwise unchanged from round 1, where I verified their repo claims against this same HEAD.
- **Round-1 non-blocking notes.** All three are taken up:
  - attempts listed as run id plus attempt, citing the HEL-1772 precedent;
  - a merge-base-relative diff check for the measured tree (D5);
  - per-spec run coverage for the HEL-2029/2048/2035 specs (D3).
- **Scope.** The timeout is unchanged. The `frontend`/`frontend-jest` jobs are not touched. Test weakening is
  excluded. ACs 1-3 map to tasks 5.1-5.4, 2.x/3.x/4.x and D5b respectively.

### Verdict: CONFIRM

### Non-blocking notes

- **D5b attributes its "no 7763 leg observed" branch to an owner quote I could not find.** The quote is "per the
  owner's instruction relayed 2026-12-11 ('If the PR run lands no 7763 leg, say so; do not claim the 7763 projection
  as measured')". I found no such text in:
  - `.concertino/runs/HEL-2087/` (events.jsonl, answer.json, evidence);
  - `.concertino/scratch/HEL-2087/`;
  - ticket.md's driver brief;
  - the Linear description.

  The decision does not need that authority. It follows from AC3's own wording ("slowest runner class seen"), and
  round 1 accepted either answer as long as it was written down. Even so, the orchestrator should either cite where
  the relay is recorded, or re-word it as a planning decision grounded in AC3. A relayed, unrecorded owner quote
  should not be the stated authority for a gate decision.
- D5a/Risks deliver an after imbalance over 15 s as "reported with its value" with no escalation. That is consistent
  with the HEL-1361 and HEL-2074 precedents, and D5a names it explicitly. The PR should state it as a known unmet
  SHALL clause, not as a pass.
