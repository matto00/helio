## Skeptic Report — final gate (round 2, skeptic-final-3.md)

Head reviewed: c88ca3aa33057aba6c1724839d9881540a0393df (branch task/cut-e2e-leg-cost/HEL-2093, draft PR #1451).
Review base resolved live: bd51630fc06e36c62a845ee9634c107ac170a389 (`resolve-review-base.sh`, exit 0).
(`next-report-number.sh` returned number=1 because the change dir holds no skeptic-final files. The orchestrator named this
file -3 because -1 and -2 already exist in the durable evidence dir, and a -1 here would collide with them.)

Verdict: ESCALATION
Question: The final head's own CI run had an EPYC 7763 e2e leg at 1319 s. Does the owner's accept-and-deliver of the unmet 7763 criterion still stand?
Options: accept-and-deliver, add-15th-leg, halt
Context: The owner ruled accept-and-deliver (events.jsonl line 48, answer_source human) on a question that said "1 of 16 legs at 1210 s", 10 s over the 1200 s line. CI run 49167704578 on c88ca3aa3 finished green (26/26 jobs). In that run, leg 5 ran on an AMD EPYC 7763 (runner record `e2e-runner-shard-5`) and took 1319 s. That is 119 s over the line, 1.40x that run's mean leg of 940 s, and 181 s under the 25-minute timeout. It is also above every 7763 leg the ticket gives as the before state (1271, 1203 and 1245 s). The run's other 7763 leg (leg 10) took 1078 s. This run is not one of the five counting attempts. It runs the post-merge tree, whose planned load per leg is about 25 weighted s higher (1418-1422 now against 1394-1399 before). The question was framed as an outlier of 10 s, so whether the acceptance covers an outlier of this size is the owner's call, not mine. On every other axis (below) I would CONFIRM.

### What I verified (with evidence)

**Spawn guard**: `assert-cwd.sh` printed READY ambient=/home/matt/Development/helio branch=task/cut-e2e-leg-cost/HEL-2093.

**(a) The merge**
- The merge f60b0489e is clean. `git diff bd51630fc HEAD --stat` equals the branch's own file list (43 files). No main file changed beyond what the branch touched.
- `e2e/shard-weights.tsv` is intact. `git diff b6d04a82d f60b0489e -- e2e/shard-weights.tsv` is empty. The file has 266 lines and still names its source runs 49053094522 49049762490 49040764743 49033105325 49032421961.
- `node scripts/e2e-shard.mjs plan 14`: legs range from 1418 to 1422 weighted s, a spread of 4 s, which is within 15 s. Twelve specs have no weight row and fall back to the default weight (hel2094, hel2096, four hel2097, hel2103, hel2106, hel2107, hel2108, hel2111, state-surface-contrast-guard-narrow-1000). That matches measurements.md, "Fourth merge".
- `node scripts/e2e-shard.selftest.mjs`: 28 cases pass, exit 0.
- **Live hook on a lane backend.** I started the backend with `e2e-backend.sh lane-start` (HELIO_E2E_TEST_HOOKS=true, keyless, lane DB helio_hel2093), then started Vite with start-servers.sh (`assert-phase servers` PASS). I probed with curl as a throwaway user:

      120 x GET /api/dashboards -> 200;  5 x -> 429
      POST /api/test-hooks/rate-limit/reset -> 204
      GET /api/dashboards -> 200

  The probe user (id 1cbab31b-fc6b-4950-807e-db70b8d7307f) was deleted afterwards with buildUserDeleteSql, by exact id.
- **Full spec files against the hook backend (2 workers, lane DB):**
  - `hel1578-home-changed-dot` + `hel1392-remount-request-burst`: 8 passed, exit 0. The test "visiting twelve pipelines" took 30.1 s; with the two 62 s sleeps it would take over 124 s, which shows the reset is taking effect. hel1392 "read > 30s" took 54.1 s (the 31 s dwell is kept).
  - `hel2029-backgrounds-pinned` + `-scrolled`, first run: 27 passed, 1 failed. "pinned … scrimmed-flat dark 390px" timed out in `openBoard` waiting for `.panel-grid-card` (30 s).
  - I re-ran both. Pinned alone: 16/16. The pair together: 28/28. I could not reproduce the failure, so I take it for local load flake, not a finding.
  - The scrolled test body is byte-identical to the block removed from pinned once indentation is normalised. Only the imports and the `LEAK_FRACTION` constant moved.
- HEL-2049's `e2e/support/db.cjs` works with the lane DB. The seeding and cleanup in every run above went through it (`deleted N recorded throwaway user(s)`).

**(b) Deleting "not charge the reset call itself" and the security properties**
- That test could not fail. Without the exemption, each reset is charged one request and then clears the bucket it was charged to, so the bucket still ends empty. Deleting it is correct.
- **I ran the mutation myself.** In a detached scratch worktree at c88ca3aa3, I changed the exempt predicate to `DraftPreviewRoutes.isDraftPreviewRequest(ctx)` only. `testOnly TestHookRateLimitResetSpec` exited 1 with 9 passed and 2 failed: "be admitted while the caller's own general bucket is exhausted, and empty it" and "reset only the caller: another user's exhausted bucket still answers 429". This matches mutations-backend.txt M6. The scratch worktree was removed afterwards.
- On the unmutated head, `testOnly` of the three hook specs exited 0: "Tests: succeeded 18, failed 0".
- **Not reachable in prod.** `TestHooksConfig.fromEnv` requires `HELIO_E2E_TEST_HOOKS` to be exactly `true` and `K_SERVICE` to be absent. When it is disabled the route is not mounted (`reject`), and the request is charged before its 404. The specs cover no flag, flag plus K_SERVICE, and the values TRUE/1/whitespace/empty.
- **Only the caller's bucket is reset.** The route resets `user:${user.id}`, the same key `RateLimitDirective.resolveKey` uses. A test checks that another user's exhausted bucket stays at 429. `InMemoryRateLimiterResetSpec` checks that other keys are untouched. The product-events limiter stays exhausted.
- **PAT gets 403.** The route checks `user.tokenId.isDefined` before calling reset, and the test confirms the session bucket stays exhausted (M4 covers this). A request with no credential gets 401, and a request without the CSRF header gets 403.
- **The deploy scan is real.** `check-no-e2e-test-hooks-in-deploy` printed "OK … (15 files scanned)". Its selftest passes all 9 cases: 6 planted mutations each fail the scan, the ci.yml control passes, and an empty tree fails. Both commands are wired into the `checks` job. `RateLimiter.reset` has one implementor (InMemoryRateLimiter).

**(c) Doc fixes**
- "Balance improves" kept its name, and a note explains why. The body now asserts only that the measured imbalance is reported, in whichever direction it moved, next to the before value with a per-CPU table, and that only the planned spread is bounded. That is accurate, and it agrees with the requirement text and the e2e/README.
- Leg factor: GitHub API jobs for run 49080206775 (head 8b2960e78) give leg 1 at 1210 s and the 14-leg mean at 877.9 s, so 1.378, which rounds to 1.38x. Runner record `e2e-runner-shard-1` says `cpu_model: AMD EPYC 7763`. The note says "against that run's mean leg", and that matches the calculation. Against the mean of the other 13 legs (852 s) the factor would be 1.42x, which the spec scenario's wording "against the run's other legs" could also mean. This is minor.
- Owner acceptance: events.jsonl line 48 is `escalation.answered`, answer `accept-and-deliver`, `answer_source: human`, escalation_id HEL-2093-1797156580842-164120. It is recorded in measurements.md and in the spec's delivery note.
- `npx openspec validate cut-e2e-leg-cost --type change --strict` prints "Change 'cut-e2e-leg-cost' is valid", exit 0.

**(d) File lengths and CI**
- No file the PR creates or grows reaches 400 lines, except `.github/workflows/ci.yml`. The largest new file is 163 lines. ApiRoutesTree.scala goes from 372 to 379 lines.
- ci.yml was already over the limit at 1007 lines and grows by 4 (two check steps). It is a workflow, not a source file. Main has grown it routinely: HEL-2087 +4, HEL-2076 +33, HEL-1996 +7. This is not blocking.
- CI run 49167704578 on c88ca3aa3 completed with conclusion success, 26/26 jobs succeeded. I did not rerun anything. e2e leg wall times in seconds:

  | leg | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 |
  |---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
  | s | 765 | 886 | 752 | 1043 | **1319** (7763) | 762 | 1026 | 717 | 803 | 1078 (7763) | 768 | 1087 | 1074 | 1086 (Xeon 8370C) |

  This is the basis of the escalation above. It is also the first leg on the Xeon 8370C this change has seen, at 1086 s.

**Acceptance criteria**
- AC1 (under 1200 s on a 7763 across 5 counting attempts): not met. The owner accepted it (line 48), but see the escalation.
- AC2 (balance): met under the owner's change-spec-line ruling (C4). The planned spread is 4 s.
- AC3 (test intent; reset test-only and proven unreachable in prod): met (b).
- AC4 (25-minute timeout unchanged): met. `timeout-minutes: 25` is unchanged.

### Non-blocking notes
- One local run of hel2029-pinned "scrimmed-flat dark 390px" failed: the card never mounted within 30 s. Two re-runs passed. This is not in the C11 flake list.
- A future spec delta could say "against the mean of the run's legs", to match how the leg factor is calculated.
