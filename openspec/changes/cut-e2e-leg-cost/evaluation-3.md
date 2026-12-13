## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed head: `c88ca3aa33057aba6c1724839d9881540a0393df`. The diff base was resolved live as `bd51630fc`
(origin/main). Cycle 2 ended at 238d9eddc. Since then the branch has: a merge of main (505cb8dc4), the commit
b6d04a82d (evaluation-2 plus the post-merge `plan 14`), a merge of main bd51630fc (f60b0489e), and the skeptic-note
fixes (c88ca3aa3).

Correction to the brief: my cycle 2 PASS was emitted on 238d9eddc, not b6d04a82d (events.jsonl line 35). The final-gate
skeptic CONFIRMs (lines 44 and 45) are on b6d04a82d.

### Owner ruling
`events.jsonl` line 48 is `escalation.answered`, `answer: accept-and-deliver`, `answer_source: human`, for escalation
`HEL-2093-1797156580842-164120`, which is the unmet 7763 criterion. Verified.

### Phase 1: Spec Review — PASS
- **Merge correctness.** The branch's net code diff against the new base (`git diff bd51630fc HEAD -- . ':!openspec'`)
  is identical to its cycle 2 net diff (`git diff 4b39fefb3 238d9eddc`) except for the 6 deleted test lines. No hunk
  was lost or altered by either merge. `e2e/shard-weights.tsv` is unchanged by the merges (same net 470-line hunk), and
  no lockfile changed.
- **`plan 14` on the head.** Legs are 1418-1422 weighted s, a 4 s spread, within the 15 s planned-spread line. 12 files
  are defaulted at 55 s each, exactly the list in `measurements.md`.
- **`e2e/support/db.cjs` (HEL-2049, merged).** `dbConnection` reads `env.E2E_DATABASE_URL || env.DATABASE_URL` and
  `DB_USER`/`DB_PASSWORD` from the process environment only, never from `backend/.env`. It throws when no URL is set
  and guards against a foreign database. The `measurements.md` statement is accurate.
- **The four doc fixes.**
  1. Leg factor: 1210 s against run 49080206775's mean leg. I recomputed that mean from the 14 job walls I took from
     the API in cycle 1: 12290 s / 14 = 877.9 s, so the factor is 1.38x. Correct.
  2. "Balance improves": the scenario was not renamed. It keeps its name, with a note that the archive refuses to drop
     a scenario of the replaced requirement. Its WHEN/THEN now says only the planned spread is bounded. That is
     consistent with ruling C4 and the requirement text. The brief's "retitled" is loose wording, not a defect.
  3. tasks.md headings are now `## 2.`-`## 5.`, and `openspec validate cut-e2e-leg-cost --strict` reports the change
     is valid.
  4. The owner acceptance is recorded in `measurements.md` and in the delta's delivery note, with the escalation id,
     line 48 and the date. It matches events.jsonl.
- CONSTRAINTS C1-C4 are still honoured, and the C1 deviation stays disclosed.

### Phase 2: Code Review — PASS
- **Test deletion.** The deleted "not charge the reset call itself to the bucket" test could never fail: each reset
  call is charged and then clears the bucket, so 5 resets followed by `exhaust` passes with or without the exemption.
  I re-ran the exemption-removal mutation myself in a detached scratch worktree (removed afterwards). I changed the
  exempt predicate to `DraftPreviewRoutes.isDraftPreviewRequest(ctx)` only, and two tests failed:
  "be admitted while the caller's own general bucket is exhausted, and empty it" and "reset only the caller: another
  user's exhausted bucket still answers 429" (9 succeeded, 2 failed). This matches M6 in `mutations-backend.txt`. The
  exemption is still proven, and the spec's "route itself SHALL NOT be refused by the general limiter" is covered.
- **Fresh gates on c88ca3aa3:**
  - `lint`, `format:check`, `check:e2e-types`: exit 0.
  - `check:e2e-shard:selftest`: 28 cases passed.
  - `check:no-e2e-test-hooks-in-deploy`: OK, 15 files; its selftest passed.
  - `check:openspec`, `check:scala-quality`, `check:e2e-user-cleanup`, `check:e2e-evidence-paths`: clean.
  - Root jest `scripts/lib/rateWindowReset.spec.ts`: 4/4.
  - Backend `testOnly` of the three hook specs plus `*RateLimit*` on lane DB `helio_hel2093`: 80 succeeded, 0 failed.
    That is 81 minus the deleted test.
- **File lengths.** No file this PR creates or grows passes ~400 lines. `ApiRoutesTree.scala` is 379 lines. `ci.yml`
  was already over the limit (1007 to 1011), as noted in cycle 1.
- **E2E.** I did not re-run e2e this cycle. The branch's e2e specs and helper are unchanged since my cycle 1 run
  (36/36). The merged `db.cjs` change is exercised by CI.

### Phase 3: UI Review — N/A
None of the triggers match.

### CI
- **c88ca3aa3, run 49167704578:** in progress at review time; nothing has failed so far.
  - Succeeded: security, docker-image, e2e-prod-build, frontend-jest 1-3.
  - In progress: frontend, backend 0-3, and all 14 e2e legs.
- **b6d04a82d, run 49091130508:** completed success.
- **238d9eddc, run 49090000840:** cancelled, superseded by the next push.
- Nothing was rerun.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- Confirm that run 49167704578 completes green, including `ci-complete`, before merge.
