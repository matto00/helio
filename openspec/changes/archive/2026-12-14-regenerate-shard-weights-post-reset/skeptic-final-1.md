## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: `7fcedd9e59278896c72797ed649b549ab8e3ba64`. Review base resolved live with
`resolve-review-base.sh`: `c1a24d060d26cd1ba85959c0bdfdd238e3a5f378`. `git ls-remote origin main` also returns
`c1a24d060`, so main has not moved. Skeptic scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-2131/skeptic-final-1/`.

### What I verified (with evidence)

- **Diff scope.** `git diff c1a24d060...HEAD --stat -- . ':!openspec'` shows one file outside the change dir:
  `e2e/shard-weights.tsv` (266+/243-). No script, workflow, spec-file or app code changed. There is no UI change, so
  step 4 (UI review) does not apply.
- **Run set is real, complete and post-HEL-2093.** I queried the GitHub API (read-only) for each of the 14 named runs.
  Every one is `CI` / `.github/workflows/ci.yml`, `push` on `main`, `run_attempt` 1, `completed`/`success`. Each was
  created at or after 2026-12-14T00:31:44Z, and HEL-2093's merge commit 3306a9a56 was committed at 00:31:41Z. All head
  SHAs match `evidence.md`.
  - I listed every main `ci.yml` push run created since 2026-12-14T00:00Z (20 runs). The 14 used are exactly the
    first-attempt successes. The other 6 are the 5 attempt-2-only successes that `evidence.md` names, plus 49331857831.
    No eligible run was left out.
  - 49331857831 (c1a24d060): `attempts/1` concluded `failure` (jobs `e2e (7)` and `ci-complete` failed). It is
    `success` now only on attempt 2, so excluding it under D1 is consistent.
- **The table reproduces byte for byte from the named runs.** I did not use the executor's downloads:
  1. I re-downloaded `playwright-json-shard-*` for all 14 runs into my own scratch. Each run has 14 report dirs, and
     `diff -r` against the executor's `art/` is identical.
  2. I generated my own `list.json` with `DEV_PORT=7563 npx playwright test --list --reporter=json --project=dev`
     (exit 0, empty stderr).
  3. I ran `node scripts/e2e-shard.mjs weights --list <mine> <14 run dirs>`: exit 0, empty stderr.
  4. `cmp` against the committed `e2e/shard-weights.tsv` is **byte-identical**.
  5. The header names the 14 run ids.
- **AC1 (>= 5 named post-HEL-2093 runs, listed): met.** 14 runs, listed in `evidence.md` and in the TSV header, and
  verified above.
- **AC2 (no spec on the 55 s default): met at base c1a24d060.** I ran `DEV_PORT=7563 node scripts/e2e-shard.mjs plan 14`
  fresh (exit 0) on the committed table.
  - Zero lines contain `defaulted`. `printPlan` (`scripts/e2e-shard/commands.mjs:65,68`) prints that token for every
    defaulted file and emits a summary line if any exist.
  - The plan prints no stale-row line.
  - 285 data rows against 262 in the base table. `comm` shows 0 old rows removed, so 23 were added.
- **AC3 (plan 14 spread <= 15 s): met.** Leg loads in my fresh plan run from 1317 to 1321 s, a spread of **4 s**. The
  spec line is `openspec/specs/e2e-ci-sharding/spec.md:69,80`. My plan output matches the committed `plan-after.txt`
  exactly (diff empty), and 285 files are assigned.
- **Named reset specs.** In the base table and the new one: `hel1578-home-changed-dot` goes 255 → 114 and
  `hel1392-remount-request-burst` goes 137 → 100, as `evidence.md` states.
- **Spot checks of the other evidence.**
  - `focus-presence-guard` is 287 → 206.
  - `hel2039-chat-opens-at-latest`, `hel2103-gradient-error-banner` and `hel2107-folder-header-heights` are new rows at
    90, 305 and 102.
  - One `profile.md` value checked against the jobs API: for run 49324600840 the slowest leg is `e2e (7)` at 1300 s,
    and the next slowest are 1155 s and 1041 s. This matches.
- **Selftest.** `node scripts/e2e-shard.selftest.mjs` passed 28 cases, exit 0.
- **Debugging law.** Not applicable: this is a data regeneration, not a bug fix.

### Verdict: CONFIRM

### Non-blocking notes

- R1 is disclosed and real. The weight of `hel2107-folder-header-heights` (102) comes only from timings taken before
  HEL-2127 rewrote the file. 49331857831 has since succeeded on attempt 2, but D1 excludes attempt-2 runs by design (a
  design-gate CONFIRMed decision). The next regeneration should pick this spec up from a later first-attempt run.
- R2: two specs have few samples (`hel2039-chat-opens-at-latest` n=2, `hel2038-converse-cutoff-recovery` n=4). This is
  disclosed.
- The README acceptance bar of >= 5 sequential after-runs cannot be met at delivery. `profile.md` states this, and the
  PR CI after-sample (task 3.3) is still to be appended. Task 3.4 (D8) applies only if a merge from main is needed
  before merge. If one happens and adds a spec, the "no default" AC must be re-checked on the merged tree.
