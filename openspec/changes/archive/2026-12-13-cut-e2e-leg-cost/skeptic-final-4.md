## Skeptic Report — final gate (round 2, skeptic-final-4.md)

Head reviewed: c88ca3aa33057aba6c1724839d9881540a0393df (branch task/cut-e2e-leg-cost/HEL-2093).
Review base resolved live: bd51630fc06e36c62a845ee9634c107ac170a389 (`resolve-review-base.sh`, exit 0); 43 files changed.
Resolved escalation input: HEL-2093-1797199655370-296404, answer accept-and-deliver.

### What I verified (with evidence)

**Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/cut-e2e-leg-cost/HEL-2093`.
Worktree HEAD = c88ca3aa3; the only untracked files are evaluation-3.md and skeptic-final-3.md.

**The owner's answer.** `.concertino/runs/HEL-2093/events.jsonl` line 61 is `escalation.answered`, answer
`accept-and-deliver`, `answer_source: human`, `resolution_channel: chat`, escalation_id HEL-2093-1797199655370-296404.
Line 62 is the duplicate the polling script wrote (role script, channel dashboard, same id and answer). Line 59 is the
skeptic ESCALATION verdict on head c88ca3aa3. Line 60 is the raised question, which states the 1319 s leg, the 1.40x factor and the
119 s overrun. The owner therefore accepted with those numbers in front of them. I do not re-raise this question.

**Security gating and caller-only reset, read from the code**
- `TestHooksConfig.fromEnv`: enabled only when `env.get("HELIO_E2E_TEST_HOOKS").contains("true") && !env.contains("K_SERVICE")`.
  It is built once, from `sys.env`, in the `ApiRoutes` default argument.
- `ApiRoutesTree`: the route is mounted only under `testHooksConfig.enabled` (else `reject`), inside the `authenticate`
  branch. The rate-limit exemption is `isDraftPreviewRequest || (enabled && isResetRequest)`, so when the hooks are disabled the
  request is charged before its 404. `isResetRequest` requires POST on exactly the whole path.
- `TestHookRoutes`: a PAT (`user.tokenId.isDefined`) gets `403` before any reset. Otherwise it resets only
  `user:${user.id.value}` on `generalRateLimiter`. That is the instance `ApiRoutesCoreWiring` passes to `RateLimitDirective`. No
  other limiter or key is reachable.
- `scripts/e2e-backend.sh` sets the flag only on the backend start line.

**Backend specs (unmutated head)**: `nice -n 19 sbt -J-Xmx3g "testOnly TestHookRateLimitResetSpec TestHooksConfigSpec
InMemoryRateLimiterResetSpec"`, lane DB `helio_hel2093`: "Total number of tests run: 18 ... Tests: succeeded 18, failed 0",
all passed. The test names cover: no flag, K_SERVICE leak, non-`true` values, caller-only reset, product-events limiter untouched,
PAT 403, no credential, no CSRF, and POST on the exact path only.

**M6 mutation (mine)**: in a detached scratch worktree at c88ca3aa3
(`.concertino/scratch/HEL-2093/skeptic-final-r4/m6`, removed afterwards), I changed the exempt predicate to
`DraftPreviewRoutes.isDraftPreviewRequest(ctx)` only. Running `testOnly TestHookRateLimitResetSpec` gave "succeeded 9, failed 2".
The two failures were "be admitted while the caller's own general bucket is exhausted, and empty it" and "reset only the caller:
another user's exhausted bucket still answers 429". This matches mutations-backend.txt M6, so the exemption is load-bearing and guarded.

**Deploy scan**: `check-no-e2e-test-hooks-in-deploy.mjs` printed "OK ... (15 files scanned)". Its selftest printed "all cases passed",
including the empty-tree-fails case. Both steps ran green in the `frontend` job of CI run 49167704578 (I checked the job steps via the API).

**Plan 14 balance**: `node scripts/e2e-shard.mjs plan 14` gives legs of 1418-1422 weighted s, a spread of 4 s (the limit is 15 s).
Twelve specs are defaulted at 55 s each, and the list matches measurements.md "Fourth merge". `e2e-shard.selftest.mjs` passes 28 cases.

**OpenSpec**: `npx openspec validate cut-e2e-leg-cost --type change --strict` printed "Change 'cut-e2e-leg-cost' is
valid", exit 0.

**CI run 49167704578 (GitHub API)**: status completed, conclusion success, headSha c88ca3aa33057aba6c1724839d9881540a0393df,
event pull_request. All 26 jobs succeeded. The e2e legs took (s): 1:765 2:886 3:752 4:1043 **5:1319** 6:762 7:1026 8:717 9:803
10:1078 11:768 12:1087 13:1074 14:1086. These numbers match skeptic-final-3. I reran nothing.

**Not independently re-run**: the full e2e spec files (optional per brief; skeptic-final-3 ran them) and the merge diff
check. I did confirm that the diff stat against the live base is the branch's own 43-file list.

**Acceptance criteria**
- AC1 (7763 under 1200 s): not met. The owner accepted this twice (line 48 for 1210 s, line 61 for 1319 s).
- AC2 (balance): met under the owner's spec-line ruling. The planned spread is 4 s.
- AC3 (intent; the reset is test-only and a test proves it is unreachable in prod): met (above).
- AC4 (25-minute timeout): `timeout-minutes: 25` is unchanged.

**Doc check on the 1319 s observation**: `grep -n '1319\|49167704578'` over measurements.md,
specs/e2e-ci-sharding/spec.md and tasks.md finds no hits. The durable record never mentions the leg or the second acceptance.

### Verdict: REFUTE

The code, security, tests, balance and CI are all CONFIRM-level. The one defect is in the delivery record. The spec
delivery note will be archived into the main spec, and later weight and leg-count decisions will read it. Today it says the worst
7763 leg was 1210 s, "4 of 33 [before] ... max 1248 s", and that the 7763 mean improved. The run on the final tree had a
1319 s leg. That leg is above every before-state 7763 leg, and the owner accepted it in a separate ruling. The note's statements
about the five counting attempts are accurate, but leaving out a known, worse observation from the shipped tree makes the
record read as a cleaner result than was measured. Its "Slowest CPU class seen ... max 1210 s" line is also stale.

### Change Requests
1. Record the post-merge observation and the second acceptance. Change docs only; do not change code or weights.
   - `openspec/changes/cut-e2e-leg-cost/measurements.md`, section "Fourth merge of origin/main (bd51630fc) and the owner's acceptance":
     add that CI run 49167704578 on head c88ca3aa3 (all green, 26/26 jobs, not a counting attempt) ran leg 5 on an EPYC 7763 at
     1319 s. That is 119 s over 1200 s, 1.40x the run's mean leg of 940 s, and 181 s under the 25-minute timeout. Its other 7763
     leg (leg 10) took 1078 s. Give the run's raw leg times. Add that the owner accepted this too (escalation
     HEL-2093-1797199655370-296404, events.jsonl line 61, `answer_source` human, accept-and-deliver). Then qualify the "Slowest CPU
     class seen" bullet (max 1210 s, around line 257), so it reads as the counting attempts' figure and not the maximum seen overall.
   - `openspec/changes/cut-e2e-leg-cost/specs/e2e-ci-sharding/spec.md`, delivery note (lines 58-65): add one sentence stating the
     1319 s 7763 leg in post-merge run 49167704578 and the owner's second accept-and-deliver. Keep "the post-merge main watch is the
     confirming measurement".
   - Re-run `npx openspec validate cut-e2e-leg-cost --type change --strict` afterwards.

### Non-blocking notes
- The delivery note is dated 2026-12-12, but the acceptance it cites is dated 2026-12-13. It may be worth aligning them while
  editing the note.
- Twelve specs plan at the 55 s default. The 1319 s leg suggests the post-merge plan underweights some of them. The escalation's
  recommendation to regenerate the weights from post-reset main runs should be raised as a follow-up triage escalation, if the
  orchestrator has not already raised it.
- events.jsonl line 58 (`escalation.answer_discarded`) precedes the answers. It is a tooling artefact, and it does not affect the
  line 61 human answer.
- A stray `sbt run` (PID 561119, about 12 minutes old before my first command) belongs to the HEL-2118 worktree (its cwd is
  `.claude/worktrees/bug/palette-e2e-open-timeout/HEL-2118/backend`). It is not mine, and I left it untouched. My two `sbt
  testOnly` runs left no process behind. I started no servers.
