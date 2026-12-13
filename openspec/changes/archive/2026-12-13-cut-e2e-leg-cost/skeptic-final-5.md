## Skeptic Report — final gate (round 3, skeptic-final-5.md)

Head reviewed: e020e8cac5afba3a01c5e1e0920bc6741ad76f87 (branch task/cut-e2e-leg-cost/HEL-2093, draft PR #1451).
Review base resolved live: bd51630fc06e36c62a845ee9634c107ac170a389 (`resolve-review-base.sh`, exit 0); 46 files in the diff.

### What I verified (with evidence)

**Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/cut-e2e-leg-cost/HEL-2093`.

**Owner acceptances (both read from `.concertino/runs/HEL-2093/events.jsonl`)**
- Line 48: `escalation.answered`, `answer: accept-and-deliver`, `answer_source: human`, `resolution_channel: chat`,
  escalation_id HEL-2093-1797156580842-164120.
- Line 61: the same fields, escalation_id HEL-2093-1797199655370-296404.
I do not treat the unmet 7763 criterion as grounds to REFUTE or escalate again.

**(2) `git diff c88ca3aa3 e020e8cac`**: 5 files, all under `openspec/changes/cut-e2e-leg-cost/`: measurements.md (+13/-1),
specs/e2e-ci-sharding/spec.md (+3/-1), and three new report files (evaluation-3.md, skeptic-final-3.md, skeptic-final-4.md).
There are no code, weight, workflow or script changes. Met.

**(1) The change request, checked against the GitHub API.** Run 49167704578 has status completed, conclusion success,
head_sha c88ca3aa33057aba6c1724839d9881540a0393df, and 26 of 26 jobs succeeded. I computed the e2e leg walls as
`completed_at - started_at` from `/actions/runs/49167704578/jobs?filter=latest`:
1:765 2:886 3:752 4:1043 5:1319 6:762 7:1026 8:717 9:803 10:1078 11:768 12:1087 13:1074 14:1086. The mean is 940.4 s.
All of these match the new text. 1319/940.4 = 1.40x, 1319 - 1200 = 119 s, and 1500 - 1319 = 181 s, which also match.
The "Slowest CPU class seen" bullet is now qualified as the counting attempts' figure and points to the new section. The
spec delivery note now has the sentence about the 1319 s leg and the second accept-and-deliver, and it keeps "the post-merge
main watch is the confirming measurement".

**However, one new sentence is false.** I took each leg's CPU class from the run's `e2e-runner-shard-N` artifacts
(`identity.txt`, the `cpu_model:` line written by the job itself). Table, persisted as
`ref=/home/matt/Development/helio/.concertino/runs/HEL-2093/evidence/.concertino/scratch/HEL-2093/skeptic-final-r5/leg-cpu-49167704578.tsv`:

| leg | s | CPU |
|---|---|---|
| 5 | 1319 | AMD EPYC 7763 |
| 7 | 1026 | AMD EPYC 7763 |
| 10 | 1078 | AMD EPYC 7763 |
| 12 | 1087 | AMD EPYC 7763 |
| 13 | 1074 | AMD EPYC 7763 |
| others | 717-1086 | 6975P-C x5, 9V74, 9V45, Platinum 8573C, Platinum 8370C |

The run had **five** 7763 legs, not two. measurements.md line 310 says "The other 7763 leg of the run (leg 10) took
1078 s." That is wrong: legs 7, 10, 12 and 13 were also on a 7763 (1026-1087 s, all under 1200 s). The 7763 mean for the
run was 1116.8 s. Anyone can re-derive this from the artifacts (artifact ids 16700195055 for shard 5 and 16698484392 for
shard 10; all 14 are listed by `/actions/runs/49167704578/artifacts`). The claim came from skeptic-final-4's change
request, and the executor copied it without checking. This sentence is the one the last round asked to be
measurement-accurate, and it will be archived. The spec delivery note does not repeat the wrong claim.

**(3) Ship-critical properties on this head**
- Prod gating: `TestHooksConfig.fromEnv` is `env.get("HELIO_E2E_TEST_HOOKS").contains("true") && !env.contains("K_SERVICE")`.
  It is built once from `sys.env` in the `ApiRoutes` default argument. The only main-code construction is `fromEnv`
  (grep). The route is mounted only when `enabled`, inside `authenticate`; otherwise it is `reject`. The rate-limit
  exemption is ANDed with `enabled`. `scripts/e2e-backend.sh` sets the flag only on its backend start line.
- Caller-only: `TestHookRoutes` resets `user:${user.id.value}` on `generalRateLimiter`. That is the same instance that
  `ApiRoutesCoreWiring` passes to `RateLimitDirective`. `InMemoryRateLimiter.reset` removes only that key.
- PAT: `user.tokenId.isDefined` gives a 403 before any reset.
- Deploy scan: `node scripts/check-no-e2e-test-hooks-in-deploy.mjs` printed "OK no deploy configuration names
  HELIO_E2E_TEST_HOOKS (15 files scanned)". The selftest printed "all cases passed", including "an empty tree is a
  failure, never a vacuous pass".
- Hook backend specs (unmutated head, lane DB helio_hel2093, `nice -n 19 sbt -J-Xmx3g "testOnly ...TestHookRateLimitResetSpec
  ...TestHooksConfigSpec ...InMemoryRateLimiterResetSpec"`): "Total number of tests run: 18 / Tests: succeeded 18, failed 0 /
  All tests passed."
- M6 mutation (mine, in a detached scratch worktree at e020e8cac, since removed): I reduced the exempt predicate to
  `DraftPreviewRoutes.isDraftPreviewRequest(ctx)`. `testOnly TestHookRateLimitResetSpec` gave "succeeded 9, failed 2".
  The two failures were "be admitted while the caller's own general bucket is exhausted, and empty it" and "reset only the
  caller: another user's exhausted bucket still answers 429". These are the named tests.
- Plan 14: `node scripts/e2e-shard.mjs plan 14` puts each leg at 1418-1422 weighted s, a spread of 4 s (limit 15 s). It
  defaults the same 12 files that measurements.md "Fourth merge" lists.
- `npx openspec validate cut-e2e-leg-cost --type change --strict` printed "Change 'cut-e2e-leg-cost' is valid", exit 0.
- File lengths (every file in the base diff): only `.github/workflows/ci.yml` (1011 lines, 1007 at base; this is the
  accepted case) and `MISTAKES.md` (577 lines, the same as base, so not grown) are over 380 lines. measurements.md is 314.

**(4) CI on e020e8cac**: run 49172184107 (CI, pull_request) finished with status completed, conclusion success, and 26 of 26 jobs
successful. I reran nothing. The e2e legs took (s): 1:1017 2:757 3:783 4:842 **5:1225** 6:776 7:896 8:682 9:828 10:904
11:770 12:1055 13:1063 14:827, a mean of 887.5 s. CPU classes from the artifacts: legs 5 and 13 ran on a 7763 (1225 s and
1063 s), and the rest ran on 6975P-C/6973P-C, 9V74 and Platinum 8370C.

### Verdict: REFUTE

The code, security gating, tests, mutation guard, balance, openspec and CI are all CONFIRM-level on this head. The change
request is met except for one sentence, and that sentence is a false measurement claim in the durable record. It is a
narrow, named, docs-only defect.

### Change Requests
1. `openspec/changes/cut-e2e-leg-cost/measurements.md`, section "Post-merge observation: run 49167704578" (line 310):
   replace "The other 7763 leg of the run (leg 10) took 1078 s." with the true figures. Five of the run's 14 legs drew an
   EPYC 7763: legs 5, 7, 10, 12 and 13, at 1319, 1026, 1078, 1087 and 1074 s (7763 mean 1116.8 s). Only leg 5 was over
   1200 s. Source: the run's `e2e-runner-shard-N` artifacts (`identity.txt` `cpu_model`). This is a docs-only change: no code
   and no weights. Re-run `openspec validate --strict` afterwards. Do not change the spec delivery note unless it is edited
   anyway; it makes no leg-count claim.

### Non-blocking notes
- Leg 5 ran on a 7763 and went over 1200 s in two consecutive green runs: 1319 s in 49167704578 and 1225 s in 49172184107
  on this head (1.38x that run's mean). The owner's two acceptances cover the 7763 criterion, so this is not a gate
  ground. Leg 5 is over the line twice in a row, though, so its plan weight may be low (for example, from defaulted files),
  not only per-VM variance. The run on this head cannot be recorded in the commit it tested. I suggest that the
  orchestrator name the 1225 s leg in the PR body or in the HEL-2131 hand-off, so the weight regeneration looks at leg 5's
  file set.
- Gate defect, independent of verdict: skeptic-final-4 asserted "Its other 7763 leg (leg 10)" without citing per-leg CPU
  evidence, and the executor and evaluator accepted it as a fact. A CPU-class claim should cite the runner artifact.
- I started no servers. My two sbt `testOnly` runs exited, and the scratch worktree is removed (`git worktree list` has no
  skeptic-final-r5 entry).
