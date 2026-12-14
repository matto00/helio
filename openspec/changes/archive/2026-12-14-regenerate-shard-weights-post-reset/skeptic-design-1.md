## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/regenerate-e2e-shard-weights/hel-2131`. Worktree HEAD is `c1a24d060d26cd1ba85959c0bdfdd238e3a5f378` (origin/main tip). The only untracked path is the change dir.
- **Current table**: the header of `e2e/shard-weights.tsv` names runs 49053094522, 49049762490, 49040764743, 49033105325 and 49032421961. `hel1578-home-changed-dot` is 255 and `hel1392-remount-request-burst` is 137, which matches the design. The table and `scripts/e2e-shard*` were last changed in 3306a9a56 (HEL-2093). Every run in the D1 window therefore ran with the current table, so D6's "before set = D1 runs" holds.
- **Run inventory** (`gh run list --workflow ci.yml --branch main`): from 3306a9a56 onward, 13 runs completed first-attempt `success`. Their ids and SHAs match the design's list exactly. Five more succeeded only on attempt 2, and those ids also match: 49197235808, 49206564228, 49208930465, 49267966845, 49274492371. Since planning, 49324600840 has finished first-attempt `success`. 49331857831 (c1a24d060) is still `in_progress`.
- **14 legs per run**: for each of the 14 first-attempt runs, the artifacts API shows 14 `playwright-json-shard-*` artifacts. The jobs API shows 15 successful e2e-named jobs per run: 14 legs plus the `e2e-prod-build` job. The design's "all with 14 e2e legs" holds, and no docs-only skip removed e2e from any run.
- **Why attempt-2 runs are excluded**: 49274492371 has 16 `playwright-json-shard-*` artifacts and 49197235808 has 15. These duplicate names are the HEL-2074 D1 hazard the design cites.
- **Tool behaviour the design relies on**:
  - `reports.mjs` `validateRunReports`: each run must have exactly `legs` reports, with `unexpected == 0` and `flaky == 0`.
  - `commands.mjs` `weightsMode`: one bad run makes the whole command throw, naming the run, so "dropped" means removing it and re-running. That is the natural reading.
  - `attribute.mjs` `weightsFromRuns`: a file missing from a run skips that run, and the median is taken over the rest (minimum 1). This is what D4 describes.
  - `partition.mjs` `resolveWeights`: a file with no row gets the median of the known rows and is listed as `defaulted`.
  - `playwright.config.ts:185` sets `retries: 0`, so on CI `flaky > 0` cannot happen. The flaky check will not quietly drop runs.
- **Defaulted-spec claim**: 34 top-level `e2e/*.spec.ts` files have no row (`comm` of `ls` against the table), which matches the design's count. The design correctly treats `plan` as the authority, because some of these are excluded by `testIgnore` or prod-build.
- **Files edited since 3306a9a56** (`git log --name-status 3306a9a56..HEAD -- e2e`):
  - c1a24d060 rewrote `hel2107-folder-header-heights` (+202/-5). Only run 49331857831 will measure it, so the median will not reflect it. D4 discloses this.
  - `hel2039-chat-opens-at-latest` (66ae4a2a2) has 2 to 3 samples.
  - `hel2038-converse-cutoff-recovery` (ac5ad0d1b, an attempt-2 run) is first measured in 49291579325. The design names this correctly.
  - Support files were also modified: `hel2029-backgrounds.ts`, `hel2103-banner.ts`, `state-surface-contrast-guard-narrow.ts` and `hel1746-ask-ui.ts`.
- **Spec conformance**:
  - The 15 s line on the PLAN, and escalating rather than hand-tuning, both match `e2e-ci-sharding` "shard balance is measured in CI" and the README's "never by hand".
  - The leg count is unchanged, so the leg-count clause of the headroom requirement does not apply.
  - The ">= 5 after runs" requirement cannot be met at delivery. Disclosing that matches the precedent: archive `2026-12-11-reweight-e2e-shards-new-specs/design.md` D7, option (b).
- **Concurrent lanes** (`git worktree list`, then a diff of each lane against c1a24d060):
  - HEL-2040 adds `e2e/hel2040-assistant-markdown.spec.ts`.
  - HEL-2125 has an untracked `e2e/hel2125-audit-id-focus-ring.spec.ts`.
  - The design names only HEL-2040.

### Verdict: REFUTE

The run-set choice (D1), the attempt-2 exclusion, the 15 s handling (D5) and the profile disclosure (D6/D7) are all sound and match ground truth. One internal contradiction blocks, because it decides whether the ticket's acceptance criteria can be met at merge.

### Change Requests

1. **D8 contradicts the design's own Goal and the ticket AC "No spec file is left on the 55 s default."**
   - The Goal says no spec that has any main CI timing may be left `defaulted` by `plan 14`.
   - D8 says that after merging main before the final gate, "the table is not regenerated again by default", and that any newly `defaulted` spec is a residual unless the spread goes over 15 s.
   - Two concurrent lanes (HEL-2040, HEL-2125) each add a new spec, so this case is likely, not hypothetical. If either merges and its main `ci.yml` run finishes first-attempt green before the final gate, D8 as written ships a spec that has main timing but is still defaulted. That breaks both the Goal and the AC.
   - Revise D8 and task 3.3 (or add a task) to say: after merging main, if `plan 14` shows a newly `defaulted` spec whose introducing commit (or a later one) has a first-attempt-green main run with 14 clean reports, add that run to the D1 set and regenerate with the same command, then re-capture `plan-after.txt` and the spread.
   - Only a spec with no such run yet may remain a residual. In that case, state explicitly in evidence and the PR that the AC is met as of the merge base and not for that spec, and name the spec. Name HEL-2125 alongside HEL-2040, or phrase it generically.

### Non-blocking notes

- D4's phrase "`e2e/support/*` suite file attributed by `--list`" is muddled. Support helpers are not suites and never appear in reports. The useful disclosure is: for each modified support file (`hel2029-backgrounds.ts`, `hel2103-banner.ts`, `state-surface-contrast-guard-narrow.ts`, `hel1746-ask-ui.ts`, `modalScrollExtent/cases.ts`), name the specs that import it and treat those specs as edited mid-window.
- Excluding attempt-2 runs may bias the sample slightly toward faster runner draws, since reruns tend to follow slow or failed legs. The effect on relative weights should be small. One sentence in evidence would close it.
- D1 says a rejected run is "dropped". The tool actually aborts the whole command, so the executor removes that run directory and re-runs. Stating this saves a round trip.
- The `hel2107` median will understate the file after its +202-line change (one sample of about 15). D4 already discloses this. Report the size of the gap (the latest run's sum against the median) so the residual is quantified.
