## Context

The backend job (`.github/workflows/ci.yml`, `backend:`) runs 4 matrix legs, `timeout-minutes: 15` (900 s), "Compile
and test" bounded at 13 min with `scripts/ci-sbt.sh --deadline 660`. Suites are packed by LPT over
`backend/project/test-suite-weights.tsv` (`backend/project/TestShards.scala`). Shard 0 alone runs the hang-diagnostics
selftest and, on a `main` push without an exact compile-cache hit, "Prune sbt CAS before save" plus both saves. On a PR
every leg runs "Prune restored sbt CAS (PR canary)" before compiling.

Before-measurements (orchestrator, `gh api .../attempts/N/jobs`, raw tables in the main checkout scratch; to be
committed by task 1). The attempts API also returns carried-over records for jobs an attempt did not re-run (same
`started_at`/`completed_at` as the earlier attempt, e.g. 46668978642 a2 `backend (0)`), so every count below and in the
committed evidence is of distinct executions: dedupe by (job name, started_at, completed_at). Seconds; pre = job start to "Compile and test" start, post = its end to job end:

| | shard 0 | shards 1-3 |
|---|---|---|
| main test step (13 runs, distinct executions) | 371-653, mean ~480 | 290-637, mean ~420-440 |
| main pre / post (no save) | 75-90 / 13-18 | 29-54 / 9-21 |
| main post with prune + save (6 runs) | 147-193 (prune 128-182) | n/a |
| PR pre (prune canary on every leg) | 184-265 (prune 107-180, selftest 44-47) | 139-226 (prune 108-183) |
| cancelled at 900 s | 46708494300 a1 (922), 46668978642 a1 (906), 46709530217 a1 (904), 46719330950 a1 (914) | none |

Why shard 0 is the long one: mostly fixed overhead (selftest ~45 s + prune 107-182 s on PR and main-save runs). Its test
step is also ~50 s longer on average than the other legs; task 2.3 checks whether that is packing drift. The slowest
run (46708494300) had all four legs slow (653/531/560/637 s test), i.e. runner variance, which no rebalance fixes.

## Goals / Non-Goals

**Goals:** every backend leg's measured worst case leaves >= 150 s under the job timeout on both PR and main-save runs, with no
CI guarantee weakened; before/after per-shard durations recorded in the PR.

**Non-Goals:** leg count (owner 4-leg cap), the 660 s deadline / 13 min step bound, the save-on-main path, the canary
running on every PR leg, which tests run.

## Decisions

**D1. Make the prune fast, measured first, output-identical.** Add per-phase elapsed-seconds lines to the script's
existing summary output (link resolution, CAS listing/comm, `ac` grep/awk, deletion, `du`). Measure locally in `report`
mode (read-only) against the worktree's own compiled `backend/target/out` and the local `~/.cache/sbt` (TMPDIR set
outside any repo per C13), and record the phase breakdown. Then replace the dominant phase's implementation (candidates:
the per-link `readlink`/`dirname`/`basename` fork loop -> one batched `find ... -printf`/`readlink -f` pass; the
`grep -roH` over ~20k `ac` files -> a single-process scan; `du -sk` x4 -> computed sizes) keeping the exact same
keep/drop sets. Proof: (a) `npm run selftest:ci-prune-sbt-cas` passes; (b) baseline = the task 1.2
commit (instrumentation only). 1.2 is proven equal to the base script by a `git diff` that is additive-only (new output
lines and the opt-in `PRUNE_SBT_CAS_DUMP_DIR` copy of `$work`'s lists before the trap, never set in CI) plus identical
summary counts (`cas: total/kept/dropped/dangling`, `ac: total/kept/dropped`) from base and 1.2 in `report` mode on the
same input. The rewrite (task 2.1) is then proven equal to 1.2 by byte-identical `keep`, `cas_drop`, `ac_drop` dumps
from both in `report` mode on the same real input; (c) a mutation (e.g. drop the CAS-dirname check) makes the selftest
or equivalence check go red. Local measurement needs a real compile first: the worktree has no `backend/target/out`
and the main checkout's (17 links) is not representative. If local
measurement shows no phase dominating (CI-disk-bound), escalate before changing anything else (D3).
Alternatives rejected: skipping/bounding the prune on main (an unpruned entry regrows -- the existing requirement
"The backend compile cache does not accumulate history"); canary on one leg only (weakens the C1 proof).

**D2. Move the hang-diagnostics selftest from shard 0 to the last backend leg** (`matrix.shard == 3`, with a comment
tying it to the matrix). It needs a JDK (jcmd) so it stays in the backend matrix (the `security` job has a 5 min bound).
Same guarantee: it still runs once per CI run. Update every reference to "shard 0" for that selftest (workflow comments,
any check script such as `check-precommit-ci-parity.mjs`, `scripts/ci-sbt-selftest/` docs) found by grep.

**D3. Raise the job timeout 15 -> 16 min (expected, stated up front).** Projection with today's numbers and the
single worst all-legs-slow test step (653 s, run 46708494300): the selftest-carrying leg on a main push is worst pre 48 +
selftest 47 + 653 + post 18 = ~766 s; shard 0 on a main save after D1/D2 is ~43 + 653 + (~10 prune + ~19 saves + 9) =
~734 s; PR legs after D1 ~ (pre minus ~170 s prune) + 653 + 18 <= ~750 s. 900 s cannot leave the 150 s target; 960 s
leaves >= 194 s on every leg. Safe because a hang is still stopped by ci-sbt's 660 s in-step deadline and the 13 min
step bound, so the extra minute is only post-step room, and 16 min stays within the existing "roughly two to three times
typical" requirement (typical legs 330-600 s). If task 3.3's measurements contradict the projection (e.g. the rewritten
prune is not fast), re-plan rather than raising further. Rewrite the "Compile and test" budget comment with the new
measured numbers and run ids.

**D4. Packing check, not blind regeneration.** Sum JUnit suite `time` per shard from the `backend-junit-reports-shard-N`
artifacts of >= 3 recent main runs and compare with the LPT-predicted loads from the tsv. Regenerate weights with the
existing `backend/project/gen-test-suite-weights.py` (HEL-1821 precedent) only if the measured per-shard spread exceeds
10 %; record the shard-assignment output before vs after either way (unchanged is a valid result).

**D5. Evidence.** Before any workflow/script edit, commit `evidence/before-timings.txt` (per-shard step timings for the
>= 5 main and the PR runs, the four cancelled runs) in this change dir. After: `evidence/after-timings.txt` from this
PR's own CI run(s) via the same extraction script (committed under `evidence/` too); both summarised in the PR body.

## Risks / Trade-offs

- Local disk is faster than the runner; phase ratios, not absolutes, guide D1. The PR's own canary prune (every leg) is
  the real after-measurement for the script; the main-save prune path can only be measured after merge.
- The test step itself reaches 637-653 s on slow runners, close to the 660 s ci-sbt deadline (C11 flake). Out of scope
  here; recorded as a residual risk in the PR (follow-up triage if the measurements support one).

## Planner Notes

- Self-approved: D2's choice of the last leg (it carries no main-only saves); D3's 150 s headroom target and the 16 min
  raise; D4's 10 % threshold. No external dependency, no product change.
