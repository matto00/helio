## Context

`scripts/e2e-shard.mjs` partitions discovered spec files across 8 legs by `e2e/shard-weights.tsv` (seconds per file,
median across CI runs of the per-run summed duration). A file with no row gets the median of current rows and is
printed `defaulted` by `plan`. HEL-2067 (e1b5d362b) regenerated the table from five main runs that predate these specs,
merged since: hel2034 (five files) + hel2064 (ae06224dc), hel2033 (three files, 76649ba9f),
`hel2047-audit-server-sort` (dd7ea5b03), hel2035 (two files, 0c65851a6), hel2048 (e7acd522a). Main runs on or after
ae06224dc: 48693336002 (ae06224dc), 48699523617 (76649ba9f), 48723777012 (dd7ea5b03, attempt 2), 48733750326
(0c65851a6, attempt 2), 48741413898 (e7acd522a, attempt 2 in progress at planning; attempt 1 failed). The README
documents the regeneration command and the `--list` mode (HEL-1778) for split/moved tests.

## Goals / Non-Goals

**Goals:** no defaulted spec in `plan` for every merged spec that has any main CI timing; a balanced plan; PR CI with
every e2e leg clearly under 25 minutes (bar: slowest leg's job time <= 22.5 min, D5). Pre-execution estimate (design
gate round 2, the five green main runs in D1): a scratch `weights` run totals 15,580 s, mean leg weight 1,947 s; R is
1.97-1.98, so the mean leg is about 988 s of Playwright plus 2.8-3.6 min overhead, 19.7-20.1 min (measured per-run mean
leg job time 17.7-21.6 min). A regeneration removes skew
only; it cannot bring the max leg below about 20 min.

**Non-Goals:** script, leg count, timeout or spec changes; weighting unmerged HEL-2029 specs.

## Decisions

1. **Run selection and replacement.** Use the five most recent main `ci.yml` runs whose 8 e2e legs all succeeded.
   The gate is `validateRunReports` (`scripts/e2e-shard/reports.mjs`), which `weights` applies: a run is rejected
   unless it has exactly 8 reports and every report has `unexpected == 0` and `flaky == 0` (so a green leg with a flaky
   test is rejected too). A run is replaced by the next older green main run when `weights` rejects it, or when its
   download fails. `gh run download` does NOT fail on duplicate-named rerun artifacts: for 48723777012 it silently kept
   one `playwright-json-shard-6`. For every chosen run with duplicate-named `playwright-json-shard-*` artifacts, evidence
   records which attempt's report was kept (its `stats.startTime` against the artifacts' `created_at`). Expected set if
   48741413898 goes green: 48741413898, 48733750326, 48723777012, 48699523617, 48693336002; otherwise 48683549612
   replaces it.
2. **Specs with fewer than five main runs.** `weightsFromRuns` (`scripts/e2e-shard/attribute.mjs`) skips runs that do
   not contain a file and takes the median of the remaining samples, so a spec in one run is weighted from that one
   sample. Evidence lists every spec merged since e1b5d362b (the 13 files above) with its sample count and weight.
3. **Spec with no main timing.** hel2048 is measured only by main run 48741413898. Poll it (bounded, inside the turn,
   at most ~40 min, as repeated bounded `gh run view` calls each under the 600 s tool timeout) and include it if it passes Decision 1. If it does not, the spec stays defaulted and evidence says
   so: the README forbids hand-editing the table, and adding a PR run as a run dir would shift every file's median with
   non-main timings. HEL-2029 specs, if it merges first, are handled the same way. The executor states which branch
   applied.
4. **`--list`.** Generate `list.json` on the worktree tree (`npx playwright test --list --reporter=json --project=dev`)
   so split/moved tests are attributed to current files; record stderr moves/drops.
5. **Capacity check, operational.** Weights are summed test durations; with 2 workers, Playwright wall per leg is about
   weight / R, R measured on the chosen runs as summed duration / Playwright wall per leg (about 1.96-1.99 on
   48733750326 and 48693336002). Job overhead (job time minus Playwright wall, both from each attempt's own job start, never the run's start) is
   measured on the same runs (about
   2.8-3.6 min). Predicted job minutes for a leg = weight / R / 60 + max measured overhead. evidence.md records R, the
   overhead, and the after-plan's predicted max and mean leg minutes.
   - **Bar: 22.5 min** (option (a) of design-gate round 2). Rationale from measured numbers: the balanced mean is about
     20 min, legs of a freshly weighted run spread about 3 min of wall (48683549612: 807-980 s), so a balanced max
     lands near 21-22 min; 22.5 min keeps 2.5 min (10%) under the 25-min timeout, more than the ~13% run-to-run noise
     band's half-width around a 20-min mean. No mean-based stop: the mean is fixed by total suite time, not by weights.
   - **Before PR:** escalate (do not proceed) only if the after-plan's predicted max leg exceeds 22.5 min.
   - **PR CI:** report every leg's job and `Run e2e` step time next to the prediction. Slowest leg <= 22.5 min: AC met.
     Between 22.5 and 25 min: one PR CI sample is noisy (total wall varied 13% across same-day main runs), so take ONE
     rerun of the e2e jobs as a second sample (named in the PR); if the slowest leg is still > 22.5 min, escalate with
     the numbers. A leg at the 25-min timeout follows C11 (one rerun, then park).
   - **Remaining capacity** (a ~20-min mean leg that only a leg-count or timeout change can lower; a non-goal here) is
     raised at Delivery as a follow-up triage escalation, never a PR blocker.
   - **Duplicate rerun artifacts for 48741413898:** if the kept `playwright-json-shard-*` report is a failed attempt's,
     fetch the passing attempt's artifact by id (`gh api repos/matto00/helio/actions/artifacts/<id>/zip`) rather than
     dropping the run, and record it.
6. **CLAUDE.md.** Append to the `GET /api/dashboards/:id/panels` entry one sentence: HEL-2048 adds a read-time
   `outputKind` (the Output's kind) on each live, resolvable Output panel, for every caller the route admits, omitted
   on other panels, removed/unbound Output panels and other routes, never persisted
   (`schemas/panels/panel.schema.json`). Verified against e7acd522a.

7. **"e2e shard balance is measured in CI" (e2e-ci-sharding spec) applies.** A weight regeneration is a change to shard
   assignment (precedent: `archive/2026-11-18-rebalance-e2e-shard-weights/design.md`). Chosen: option (b), disclosure,
   plus the parts that cost no waiting. Delivered: a `profile.md` in the change dir with, for the five before runs (D1
   set, before this table), each leg's median and max job wall (`completedAt - startedAt` of each attempt's own job,
   not the run's start) and `Run e2e` step, and the before imbalance (slowest leg's median test step minus the mean of
   the legs' median test steps); and the same per-leg figures for the PR CI run(s) as the after sample. NOT met at
   Delivery, stated in design.md and the PR: >= 5 counting after runs (main runs after merge do not exist yet; the
   owner ruled on 2026-12-11 that this ship now, because main keeps hitting the 25-min timeout), the 25-run before
   imbalance, the same-window count-based control (no count-based sharding has existed since HEL-1361), and the 15 s
   line (accepted as unmet at HEL-1361). The after imbalance from PR runs is indicative only.
8. **"e2e CI legs keep headroom under the job timeout" (e2e-ci-sharding spec) is NOT met on main today and this change
   cannot meet it.** Measured max leg per run (job wall): 48693336002 22.8, 48699523617 24.9, 48723777012 24.8,
   48733750326 23.3, 48683549612 19.7 min (design gate round 2, `.concertino/scratch/HEL-2074/skeptic-design-2/`), against
   the requirement's 20-min line; the balanced mean is about 20 min. The 22.5-min bar in D5 is this ticket's AC bar
   ("well under 25"), not compliance with that requirement. At Delivery the orchestrator raises a follow-up triage
   escalation reporting the requirement as not met with the measured table, per its "A leg slower than 20 minutes"
   scenario, naming leg count or per-leg cost (never the timeout) as the lever.

## Risks / Trade-offs

- CI timings vary by runner; a median of five absorbs most of it, but one-sample specs (hel2035, hel2048) carry noise.
- New specs merged after regeneration (HEL-2029) default again; a later regeneration is expected.
- Concurrent merges to main may add specs before this PR merges; merge from main before the final gate and re-run
  `plan` to report any new defaulted spec.

## Planner Notes

- Self-approved: `skip_specs: true` (no requirement change); folded CLAUDE.md line per owner ruling.
- Design gate round 1 (REFUTE) revisions applied: operational capacity check (D5), replacement rule (D1), hel2047 added.
