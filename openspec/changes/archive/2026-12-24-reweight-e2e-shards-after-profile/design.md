## Context

`scripts/e2e-shard.mjs` splits the discovered specs over 14 legs by `e2e/shard-weights.tsv` (per file: median across
runs of the per-run summed duration). HEL-2131 (1a3c8c17a) made the current table. Its archived `profile.md` holds the
before-profile and says the after-profile could not exist at delivery.

Probed at planning (all artifacts are in the main checkout's `.concertino/scratch/HEL-2152/`: `main-runs.tsv`,
`green1.txt`, `art/<run>`, `runner/<run>` with `jobs.json`, `list.json`, `profile.mjs`, `cand.mjs`, `oos.mjs`):

- 81 main push runs of `ci.yml` since 2026-12-14T17:20Z. 44 of them, from 49357901311 (1a3c8c17a) to 51569284925
  (211392b7a), have `attempt` 1 and conclusion `success`; each has 14 test reports and 14 runner records.
- `plan 14` on c150c80cd: 53 specs defaulted.
- Same spec, by CPU, against the Xeon 6975P-C (latest 13 runs): EPYC 7763 1.44x, Xeon 8370C 1.44x, Xeon 8573C 1.29x,
  EPYC 9V74 1.16x, EPYC 9V45 1.01x.
- In the latest 13 runs, all 36 legs on a 7763 took over 1200 s (1203 to 1499 s, mean 1347 s).

## Goals / Non-Goals

**Goals:** the after-profile; a regenerated table with no spec on the default and a planned spread of at most 15 s; a
numbered answer to "are weights alone enough for 20 minutes?".

**Non-Goals:** anything in the proposal's non-goals.

## Decisions

1. **Weight set: all 44 first-attempt-green runs that used the current table.** `weights --list` with the 44 run
   directories. A leg draws one CPU per run, so a per-run sample of a file carries up to 1.44x of runner speed. More
   runs average that out. Checked out of sample at planning: with the scoring runs held out of the weights (the CPU factors were
   fitted on all 13 newest runs, the held-out ones included, a small effect), and the load of each planned leg computed
   from CPU-corrected spec times, the heaviest leg over the mean leg is 1.106 to 1.121 for the current
   table, 1.031 to 1.062 for weights from the 6 to 15 newest other runs, and 1.018 to 1.026 for weights from all other
   runs. The cost is that a file edited inside the window mixes old and new timings (decision 4).
   - Runs green only on attempt 2 are excluded (their reports mix attempts and runners), as are failed and cancelled
     runs. `weights` itself refuses a run without exactly 14 clean reports. A run it refuses is dropped and named.
   - Every used run is named, with commit, date and attempt, in `evidence.md`. Attempt is read from the API.
2. **After-profile sets.** The spec asks for "at least five sequential CI runs". Read as: runs in commit order, where a
   run that does not count (red, cancelled, or green on a later attempt) is excluded and never replaced by reordering.
   Two sets are reported so the reading does not matter:
   - **A, strictly consecutive:** 49392493064, 49408307732, 49419575016, 49441982033, 49457140179. These are five
     neighbouring main runs with no run of any kind between them, all green on attempt 1.
   - **B, the state now:** the 13 newest counting runs, 50933026154 to 51569284925, with the skipped runs between them
     listed. Set B shows what the table does with 2026-12-24's tree.
   Set B counts survivors only: a run whose leg hit the 25-minute limit is excluded by the spec, and that is the tail
   this ticket is about. So `profile.md` also gives, for each skipped run in the set B window, attempt 1's result and
   reason, its slowest e2e leg and that leg's job time (from the attempt-1 jobs API,
   `actions/runs/<id>/attempts/1/jobs`), and beside the set B tables the number of runs in the window that hit the limit
   (6 of 28 by the design gate's count, to be derived again). It says that set B's maxima, and everything derived from
   them, are cut off at 1500 s. The skipped runs stay out of the medians and out of the weight set.
   Per set: per leg median and max of job wall and of the `Run e2e` step, the measured imbalance (slowest leg's median
   step minus the mean of the 14 medians), per-CPU table (legs, share, mean and max job, legs over 1200 s), slowest leg
   per run with its CPU and its factor against the run's mean leg. HEL-2131's before numbers are quoted beside them.
3. **`--list`.** `npx playwright test --list --reporter=json --project=dev` on the worktree tree. The generator's stderr
   (moves and drops) is kept.
4. **Few samples and edited files.** `evidence.md` lists every spec that was on the default, with its new weight and
   sample count; every spec with fewer than 5 samples; and every spec file edited (not only added) on main after
   1a3c8c17a, directly or through an `e2e/support/` file it imports, with its median, the median of the runs that contain
   its last edit, and the gap. Large gaps are disclosed. They are never corrected by hand.
5. **Planned spread at most 15 s.** `plan 14` before and after. Over 15 s is an escalation, not a tweak.
6. **Runner speed against weights.** `profile.md` reports the same-spec CPU factors and the CPU-corrected leg loads
   (heaviest over mean) of the current and the new plan. From set B it derives, for 14 to 20 legs
   at an even split with the fixed per-leg overhead (job minus `Run e2e` step) kept, both the expected 7763 leg and the
   slowest one. The slowest one applies the observed leg-to-leg variation of set B's 7763 legs (actual step against the
   step predicted from the leg's CPU-corrected load), and the table also gives the share of 7763 legs over 1200 s. It
   names the leg count at which each of the two is under 1200 s, says that the variation is itself cut off at 1500 s, and
   is labelled a projection. It states plainly what the new weights alone buy at 14 legs: whether 7763 legs still pass
   1200 s, and whether they are expected under the 1500 s limit. The PR repeats that, so nobody reads this change as
   meeting the 20-minute line. The executor derives these numbers from the data and does not copy them from a report. It also says whether splitting the
   slowest spec helps (the slowest file against the mean leg load). No leg count or time limit is changed; the spec's
   "a leg slower than 20 minutes ... leg count or per-leg cost is revisited" clause is answered by that report, which
   goes to the driver and the PR.
7. **The after sample of this change.** Main runs with the new table do not exist before the merge. As in HEL-2131, the
   PR's own CI run is recorded as an indicative sample, and the missing 5-run after-profile is stated as a gap in
   `profile.md` and the PR.
8. **Merge from main before the final gate.** Regenerate `list.json` and re-run `plan 14` on the merged tree. If a new
   spec is defaulted and a first-attempt-green main run contains it, add that run (and every counting run before it) and
   regenerate everything. A spec with no such run is named as a residual.

## Risks / Trade-offs

- The table's absolute seconds are medians across runs and CPUs, so they are not a wall-time forecast. Only the
  relative sizes matter for the split.
- The window spans 10 days in which specs grew. New specs carry only recent samples and so weigh slightly high against
  old ones. The out-of-sample check above includes this effect.
- Artifacts expire 14 days after each run (the oldest from 2026-12-28), so the regeneration cannot be repeated later
  from GitHub. The set of runs and the numbers are therefore recorded here.

## Planner Notes

- Self-approved: `skip_specs: true` (data-only change); 44 runs instead of 13 (decision 1); two after sets.
- The analysis scripts are scratch tools, not product. Copies go to `.concertino/runs/HEL-2152/evidence/`.
