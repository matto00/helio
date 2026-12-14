## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)

- **Spawn-cwd guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/regenerate-e2e-shard-weights/hel-2131`. The worktree HEAD is `c1a24d060d26cd1ba85959c0bdfdd238e3a5f378`, and the change dir is the only untracked path.
- **Round 1 change request is resolved.**
  - D8 now regenerates the table after a merge from main whenever `plan 14` shows a newly `defaulted` spec that has a first-attempt-green main run with 14 clean reports.
  - Only a spec with no such run may remain defaulted. It is named as a residual, together with its merge base.
  - Task 3.4 implements this.
  - HEL-2125 is named alongside HEL-2040, and the wording covers any other spec too.
  - D8 is now consistent with the Goal.
- **Round 1 non-blocking notes are all folded in.** D4 now lists the specs that import each modified support file. D1 states the attempt-2 bias sentence and the drop-and-re-run mechanics. D4 quantifies the hel2107 gap.
- **Run inventory, re-derived** with `gh run list --workflow ci.yml --branch main`. From 3306a9a56 (the HEL-2093 merge) onward:
  - The 13 first-attempt `success` ids and SHAs match the design exactly.
  - The 5 attempt-2 runs match: 49197235808, 49206564228, 49208930465, 49267966845, 49274492371.
  - 49324600840 (5fd3dd0da) has since completed first-attempt `success`.
  - 49331857831 (c1a24d060) is still `in_progress`. D3's bounded poll handles this.
- **Artifact integrity.** The artifacts API shows 14 `playwright-json-shard-*` artifacts for each of the 14 first-attempt runs (13 + 49324600840), with 14 unique names each, so there are no duplicates. They expire on 2026-12-28, so there is no retention risk. `e2e-runner-shard-1..14` artifacts exist (checked on 49318114498), so the per-CPU-model table in D6 can be built.
- **Tool behaviour the design depends on**, read in `scripts/e2e-shard/*.mjs`:
  - `reports.mjs` `validateRunReports`: each run must have exactly 14 reports, with `unexpected == 0` and `flaky == 0`. `DEFAULT_E2E_LEGS = 14`.
  - `commands.mjs` `weightsMode`: one bad run throws `<runDir basename>: ...` and aborts the command. This matches D1's "remove that run directory and re-run".
  - The header `# Runs:` lists the run-dir basenames, so `<scratch>/art/<runId>` records the run ids in the table itself. That satisfies the AC "runs are listed".
  - `attribute.mjs` `weightsFromRuns`: a file missing from a run skips that run, and the weight is the median of the rest (minimum 1). This matches D4.
  - `partition.mjs` / `printPlan`: a file with no row is marked `(defaulted)` and listed. Each leg prints `Ns weighted`, so the spread is computable as D5 says.
  - `playwright.config.ts:185` sets `retries: 0`. An unset `DEV_PORT` only warns.
- **Window edits**, from `git log --name-status 3306a9a56..HEAD -- e2e`:
  - The modified support files match D4's list: `hel2029-backgrounds.ts`, `hel2103-banner.ts`, `state-surface-contrast-guard-narrow.ts`, `hel1746-ask-ui.ts`, `modalScrollExtent/cases.ts`.
  - c1a24d060 changes `hel2107-folder-header-heights.spec.ts` by +202/-5, as the design states.
  - `hel2038-converse-cutoff-recovery` was added in ac5ad0d1b, whose run was attempt 2. The design's claim that it is first measured in 49291579325 holds.
  - `focus-presence-guard.spec.ts` (287 s) was modified in 8fb38903e. D4's "every e2e spec file modified on main" covers it generically.
- **Current table.** The header names 5 pre-reset runs. `hel1578-home-changed-dot` is 255 and `hel1392-remount-request-burst` is 137, which matches the proposal.
- **Spec conformance** (`openspec/specs/e2e-ci-sharding/spec.md:62-72`):
  - The 15 s line is applied to the PLAN, and the plan is to escalate rather than tune if it is exceeded (D5). This matches the requirement and the README's "never by hand".
  - The requirement asks for at least 5 sequential after-runs. D6 discloses that these cannot exist at delivery, following the precedent of the 2026-12-11 archive.
  - The leg count does not change, so the leg-count clause of the headroom requirement does not apply (D7).
- **Scope.** The change touches data and evidence only: no script, workflow or spec-file changes. Every AC maps to a task:
  - "regenerated from at least 5 named runs": tasks 1.3, 2.2 and 2.4.
  - "no spec left on the default": tasks 2.3, 2.4 and 3.4, with D8.
  - "plan 14 spread within 15 s": task 2.3.

### Verdict: CONFIRM

### Non-blocking notes

- There is no root `node_modules` in the worktree, and `@playwright/test` is a root `package.json` devDependency, so a root `npm ci` is required. Task 1.1 says "if needed"; it is needed. Run it with `nice -n 19`, the same as the frontend install.
- `weights ... > e2e/shard-weights.tsv` truncates the table before the command can throw. If one run is rejected, the file is left empty or partial. Write the output to scratch first, then copy it only on exit 0. The contents stay unedited, so this does not count as a hand edit.
- The Goal narrows the AC from "No spec file is left on the 55 s default" to specs that have main CI timing. That is unavoidable, and D8 discloses it. If the final gate does find such a residual, the orchestrator should treat it as a ruling for the owner or auditor, not as an AC that is met.
- `focus-presence-guard` is the heaviest edited-in-window spec. HEL-2124 changed it in 8fb38903e, so include its pre-edit and post-edit per-run sums in the D4 table.
