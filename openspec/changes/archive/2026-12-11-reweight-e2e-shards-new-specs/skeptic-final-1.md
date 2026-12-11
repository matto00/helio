## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 78c818382d1cf1366bda35fbbaa473aba54300dc. Review base resolved live with `resolve-review-base.sh`:
e7acd522a12a0f1c58f791158a48349b845ef7ae. That is still origin/main after `git fetch` (no newer main commit). The diff
outside the change dir touches `CLAUDE.md` (1 line) and `e2e/shard-weights.tsv` only.

### What I verified (with evidence)

The scratch for this review is in `.concertino/scratch/HEL-2074/skeptic-final/` of the main checkout. I did not reuse
the executor's or the evaluator's downloads.

- **Run selection (D1).** `gh run list --workflow ci.yml --branch main --event push` shows that the five most recent
  completed runs are 48741413898, 48733750326, 48723777012, 48699523617 and 48693336002. All five are `success`, and
  they match the TSV header. The next older run is 48683549612, which is HEL-2067's own commit e1b5d362b. No newer
  green run was skipped.
- **Duplicate artifacts.** I listed artifacts through the API. 48741413898 and 48723777012 each have two
  `playwright-json-shard-6` artifacts. In both runs I kept the newest, 16502612113 and 16493807731, as evidence.md
  says.
- **AC 1: regenerated with `weights --list`, no hand edits.** I downloaded all 40 kept artifacts fresh by id. I ran
  `npm ci` and then `npx playwright test --list --reporter=json --project=dev` on the worktree, which exited 0 with
  empty stderr. Then I ran `node scripts/e2e-shard.mjs weights --list <list> <5 runs>`. It exited 0 with empty stderr,
  and `cmp` shows its output is **byte-identical** to the committed `e2e/shard-weights.tsv`. In my own scan, every run
  has 8 reports with unexpected 0 and flaky 0.
- **AC 2 first half: no defaulted specs.** I ran `plan` (DEV_PORT=7506). It contains 0 occurrences of "defaulted", and
  its legs are 1977-1981 s, the same as plan-after.txt. plan-before.txt lists exactly the 13 specs that the new TSV adds
  (`comm` of the base TSV against the new one). The new TSV removes no rows and has no rows for files missing from
  disk.
- **D2/D3 sample counts.** In my per-run file scan, hel2033 appears in 4 runs, hel2047 in 3, hel2035 in 2 and hel2048
  in 1 (48741413898). This matches the evidence.md table. hel2048 took the D3 "green, included" branch, and that is
  correct.
- **CLAUDE.md fold-in.** I checked it against e7acd522a, in `PublicPanelListResolver.scala` lines 102-140 and the
  `outputKind` entry of `schemas/panels/panel.schema.json`. The sentence matches the code on every point:
  - `outputKind` is present only on a live Output panel whose kind resolves;
  - it is omitted on removed and unbound Output panels, on other panel types and on other routes;
  - every admitted caller gets it, and it is never persisted;
  - an undecodable kind logs a WARN and is served without `outputKind`. `isRemoved` checks only `liveKinds.contains`,
    so such a panel is not marked removed.
  The edit is one line, inside that one entry.
- **Gates.** `node scripts/e2e-shard.selftest.mjs` passed 28 cases. `prettier --check` on CLAUDE.md and the change
  dir's markdown is clean. No script, workflow, `ci.yml` frontend-job or spec file changed.
- **Profile / capacity figures.** I spot-checked 48741413898 against the jobs API for attempts 1 and 2. Leg 8 took
  1413 s and the re-run of leg 6 took 1151 s, which matches profile.md. The D5 arithmetic also holds:
  1981 / 1.975 / 60 + 3.8 = 20.5 min, under the 22.5-min bar.

### Plan for the deferred items (task 3.3, D8): sound

- **3.3.** It reports every leg's job time and `Run e2e` step time against the 20.5-min prediction. The rules are:
  - slowest leg at or under 22.5 min: the AC is met;
  - slowest leg between 22.5 and 25 min: take one rerun as a second sample, then escalate with the numbers;
  - a leg hits the 25-min timeout: C11 applies (one named rerun, then park).

  The rules are concrete and decidable, and the 22.5-min bar is justified from measured spread.

  The D8 profile supports the premise that rebalancing helps. Each run's slowest leg ran at 0.995-1.009 x the others'
  wall per summed second, so the slow legs carried more real work than their weights said. The runners were not slow.
- **D8.** It honestly states that the spec's 20-min headroom line is not met on main, and that this change cannot meet
  it. The balanced mean is about 20.5 min. D8 sends that to a follow-up triage escalation at Delivery, naming leg count
  or per-leg cost, never the timeout, as the lever. It is never treated as a PR blocker. That is the correct
  disposition.
- **AC 2 second half.** "The next main run's slowest e2e job is well under 25 minutes" can only be measured after merge.
  The plan substitutes PR CI legs. That is a reasonable proxy, and the PR should say that the post-merge main run is
  the literal check.

### Verdict: CONFIRM

### Non-blocking notes

- profile.md says the after sample will be added "to this file (or the PR body)". Put it in the PR body. A commit to
  profile.md after this gate moves HEAD past the `head_sha` reviewed here, and that would need a re-gate before merge.
- One- and two-sample weights (hel2048 and hel2035) are noisy. That is disclosed. The next regeneration should pick
  them up together with HEL-2029's specs.
