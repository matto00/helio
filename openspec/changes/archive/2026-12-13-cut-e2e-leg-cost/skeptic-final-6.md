## Skeptic Report — final gate (round 4, skeptic-final-6.md)

Reviewed head: 47db52b30ac53d48eb87a42def9344ecaaea45e5 (`git rev-parse HEAD` in the lane worktree; PR #1451 `headRefOid` is the same SHA, still a draft).
Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/cut-e2e-leg-cost/HEL-2093`.

### What I verified (with evidence)

**Budget extension.** `events.jsonl` line 77 raised escalation `HEL-2093-1797202326766-33c072` (options proceed-to-delivery, extend-final-gate, halt). Line 79 (`resolution_channel` chat) and line 80 (dashboard) answer it `extend-final-gate` with `answer_source: "human"`. Line 78 is an `answer_discarded` for the same id, followed by the human answers. Lines 48 and 61 are human `accept-and-deliver` answers (escalations ...164120 and ...296404). The 7763 criterion is owner-accepted, so it is not grounds for REFUTE.

**(1) CPU classes and leg times for runs 49167704578 and 49172184107 (measurements.md:305-318).**
- Jobs API (`/actions/runs/<id>/jobs?filter=latest`, completed_at minus started_at). I read these myself.
  - 49167704578 (head c88ca3aa3, success): 765, 886, 752, 1043, 1319, 762, 1026, 717, 803, 1078, 768, 1087, 1074, 1086. This matches the doc. The mean is 940.4 (doc: 940). 1319/940.4 = 1.40x and 1500-1319 = 181. Both match.
  - 49172184107 (head e020e8cac, success): 1017, 757, 783, 842, 1225, 776, 896, 682, 828, 904, 770, 1055, 1063, 827. This matches the doc. The mean is 887.5, which matches.
- Runner artifacts: I fetched them with `gh run download <id> -p 'e2e-runner-shard-*'` into scratch `skeptic-final-r6/art-<id>/` and read `cpu_model` from each `identity.txt`.
  - 49167704578:
    - EPYC 7763 on legs 5, 7, 10, 12 and 13.
    - Xeon 6975P-C on legs 1, 3, 6, 8 and 9.
    - Leg 2: EPYC 9V74. Leg 4: Xeon Platinum 8573C. Leg 11: EPYC 9V45. Leg 14: Xeon Platinum 8370C.
    - Every class and every leg time in the doc matches.
    - The 7763 mean is (1319+1026+1078+1087+1074)/5 = 1116.8, which matches. Only leg 5 is over 1200 s, which matches.
  - 49172184107:
    - EPYC 7763 on legs 5 and 13 only.
    - Leg 12 is the only Xeon 8370C.
    - Others: 6975P-C on legs 1-4, 8, 9, 11 and 14; 6973P-C on leg 6; 9V74 on legs 7 and 10.
    - The doc's claims match: "leg 5 ... 7763 at 1225 s (25 s over)", "the other 7763 leg, leg 13, took 1063 s" and "leg 12 was the Xeon 8370C (1055 s)".
- Internal consistency:
  - "This is a second 7763 leg over the 20-minute line" refers to leg 5 at 1319 s. The first such leg is the counting attempts' single over-line 7763 leg (run 49080206775 leg 1, 1210 s; measurements.md:229/262, spec delivery note). So "second" is correct.
  - 49172184107's 1225 s leg is not counted in that sentence. The doc describes it separately as "over 1200 s on a 7763 in two consecutive green runs", which is accurate.
  - The paragraph asserts no CPU class I did not read from an artifact.
  - The spec delivery note (`specs/e2e-ci-sharding/spec.md:64-67`) mentions only 49167704578 leg 5 on a 7763 at 1319 s. That is consistent.

**(2) Docs-only delta.** `git diff --name-status e020e8cac 47db52b30` lists only three files, all reports or docs:
- A `evaluation-4.md`
- M `measurements.md` (+9/-2, the paragraph above)
- A `skeptic-final-5.md`

**(3) Ship-critical properties on this head.**
- **Test-only gate.** `TestHooksConfig.fromEnv` = `env.get("HELIO_E2E_TEST_HOOKS").contains("true") && !env.contains("K_SERVICE")`. That means the exact string AND no K_SERVICE. Its only production construction site is the `ApiRoutes` default (`sys.env`).
- **Not mounted when off.** `ApiRoutesTree` mounts `TestHookRoutes` only `if (testHooksConfig.enabled)`. The limiter exemption is also gated on `enabled`.
- **Caller-only, PAT refused.** `TestHookRoutes` resets only `s"user:${user.id.value}"`. If `user.tokenId.isDefined` it returns 403 and touches nothing.
- **Three hook specs pass.** I ran them in a detached scratch worktree at 47db52b30: `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.TestHookRateLimitResetSpec com.helio.api.http.TestHooksConfigSpec com.helio.services.ratelimit.InMemoryRateLimiterResetSpec"`. Result: EXIT=0, `Tests: succeeded 18, failed 0`. The 18 named tests include:
  - "refuse a Personal Access Token with 403 and reset nothing"
  - "reset only the caller: another user's exhausted bucket still answers 429"
  - "be absent on Cloud Run even when the flag leaks (K_SERVICE present)"
  - "be absent for a flag value other than exactly true"
- **M6 mutation fails its named tests.** In the same scratch copy I cut the exempt predicate down to `DraftPreviewRoutes.isDraftPreviewRequest(ctx)` and ran the same command. Result: EXIT=1, `succeeded 16, failed 2`. The two failures are exactly the named tests:
  - "be admitted while the caller's own general bucket is exhausted, and empty it"
  - "reset only the caller: another user's exhausted bucket still answers 429"
  
  I reverted the mutation (`git checkout -- backend`) and removed the scratch worktree with `git worktree remove`. The lane worktree was never modified.
- **Deploy scan.**
  - `node scripts/check-no-e2e-test-hooks-in-deploy.mjs`: `OK ... (15 files scanned)`, EXIT=0.
  - The selftest passes all cases, with EXIT=0. Its cases are: a flag planted in the Dockerfile is caught, a flag planted in backend/Dockerfile is caught, ci.yml is allowed as the control, and an empty tree is a failure.
  - Both are wired into CI at `ci.yml:73-74`.
- **Plan 14.** `node scripts/e2e-shard.mjs plan 14` gives legs of 1418-1422 weighted s. The spread is 4 s, within the 15 s line.
- **OpenSpec.** `openspec validate cut-e2e-leg-cost --type change --strict` prints `Change 'cut-e2e-leg-cost' is valid`, EXIT=0.
- **File length.** I checked every non-openspec file in `git diff <live base bd51630fc>...HEAD` for more than 380 lines. Only two hits:
  - `ci.yml` (1011, base 1007): the known accepted case.
  - `MISTAKES.md` (577, base 577): not grown.
  
  No created or grown file is past ~400 lines. The largest change-dir file, `measurements.md`, is 321 lines.

**(4) CI on 47db52b30.**
- Run 49176075681 (CI): `completed/success`, 26 of 26 jobs succeeded, including `ci-complete`. Run 49176070794 (PR #1451): success. I waited for it inside the review with `gh run watch` and reran nothing.
- e2e leg walls: 1010, 954, 1060, 852, 1195, 937, 1073, 711, 821, 819, 903, 773, 1046, 1130. All are under 1200 s; leg 5 is 1195 s.
- I did not download this run's runner identities, so I state no CPU class for it.

### Verdict: CONFIRM

The one-sentence defect that skeptic-final-5 refuted is fixed. Every CPU class and leg time for both runs matches the runner artifacts and the jobs API. The delta since e020e8cac is docs and reports only, and the ship-critical properties hold on this head. CI is green.

### Non-blocking notes
- Leg 5 on this head's run took 1195 s, 5 s under the line. That makes three consecutive green runs where leg 5 was at or near 1200 s (1319, 1225, 1195). This supports the doc's pointer that HEL-2131 should look at leg 5's file set.
- `openspec/changes/cut-e2e-leg-cost/evaluation-5.md` is untracked in the lane worktree. It is the evaluator's file, not mine. The executor or orchestrator should commit or discard it before delivery.
- Gate-defect check (CON-160): none of my conclusions rest on mtime ordering. All evidence is API values, artifact contents and command exit codes.
