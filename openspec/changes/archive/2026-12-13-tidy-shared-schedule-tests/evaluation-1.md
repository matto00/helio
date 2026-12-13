## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `321dfd0a3febc77659d5dd64b856aee04d464b2a`. The diff base was resolved live as `fcdb0228a60a2eb445d250dfe639d58ee019efb6` (origin/main). The branch is not pushed yet.

### Phase 1: Spec Review — FAIL

The acceptance criteria are all met. I checked each one independently:

- **AC1: a leak names the leaked pipeline.** I added a leak mutation in a scratch detached worktree (`Seeds.grant(privilegedDb, priv, Some(userB), "viewer")`). The spec failed at `PipelineScheduleSharedListRlsRoutesSpec.scala:37` with:
  `for ...b2: extra (leaked): [A private]; missing: []; duplicated: []: Vector("A private", ...) was not equal to List(...)`
- **Duplicates are caught too (beyond the AC).** I added a duplicate mutation in `PipelineScheduleService.listEnabledWithShared` (`granted = roles`). Two tests failed, each naming the doubled pipeline:
  - `duplicated: [B owned]`
  - `duplicated: [A self-granted]`

  Both now report `extra: []`, which matches the refined helper.
- **The names check comes before every role assertion.** `roles(user, expected)` (lines 43-46) calls `assertNames` first. `assertNames` reads only `pipelineName`. All six former `roles(...) shouldBe` sites go through it, including the old `keySet`/`values.toSet` pair and `shouldBe empty`.
- **AC2: the "one schedule read" claim is asserted.** I checked the fetch path:
  - The only dispatch site is `ResourceContextList.tsx:87`.
  - The thunk's `condition` dedupes while the status is `loading` and refetches only after the max age.

  So the count is deterministically 1 up to the settle point. The assertion `toEqual([stringContaining("include=shared")])` fails on 0 reads and on 2 or more. My green run proves the listener observes the real request: an empty array would have failed.
- **AC3: a source with no `nextRunAt` validates, and a test proves it.** I reverted the schema to base in the scratch worktree. The new test failed with `$.sources[0].nextRunAt: is missing but it is required`, on a route-produced body. It is green on HEAD.

**Issue (C12 / design.md Decision 3 / task 3.1):**
- **What the rules require.** design.md Decision 3 says the red run "is committed as .txt before the schema edit". Lane constraint C12 says: "Record and COMMIT the red run (as .txt) ... before implementation code. If the hook refuses a red commit, keep the .txt and say so."
- **What happened.** `evidence/red-4-schema-source-nextrunat.txt` was committed in the same commit as the schema edit (`321dfd0a3`).
- **It was not disclosed.** Task 3.1 is marked `[x]`, and neither files-modified.md nor the evidence mentions the deviation.
- **A separate red commit was possible.** The pre-commit hook does not run sbt.
- **The red itself is real.** I reproduced it, and the executor's scratch red output exists. What is missing is the committed ordering that the binding constraint requires.

### Phase 2: Code Review — PASS

Gates I ran myself in WORKTREE_PATH (no `frontend/**` files changed; I ran the relevant gates anyway):

- **`npm run lint`:** clean.
- **`npm run format:check`:** clean.
- **`npm run check:schemas`:** schema drift in sync (176 checked).
- **Other repo checks:** `check:openspec`, `check:spec-structure`, `check:scala-quality` and `check:e2e-types` all clean.
- **Frontend jest (schedule suites, 3 workers):** 21/21. The executor's hook log shows the full root and frontend suites green (1373 + 12200). I did not re-run those.
- **Backend:** `nice -n 19 sbt -J-Xmx3g testOnly` of `PipelineScheduleSharedListRlsRoutesSpec`, `PipelineScheduleListRoutesSpec` and `PipelineScheduleSharedListSeamSpec`: 19/19, fresh run. I used small shards per the lane constraints, not `testFull`.
- **e2e:** `e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts`, `--workers=2 --repeat-each=3`, lane DB `helio_hel2115`: 9/9 passed, and 18 throwaway users were cleaned up. I confirmed that `e2e/support/db.cjs` strips `jdbc:` and accepts the `?user=` URL form.

Code review notes:
- **File lengths:** 119, 195, 163 and 84 lines, all well under ~400.
- **No production code changed.** The schema `description` was updated to cover the source item.
- **The canonical spec delta matches the test.**
- **No dead code, no `any`, no inline FQNs.**

### Phase 3: UI Review — PASS

- **Why it was triggered:** `schemas/**` changed. The UI behavior is unchanged: this is a schema relaxation only, and the frontend normalizer already handles `?? null`.
- **Desktop and phone:** the e2e above covers the grantee side list's happy path, the read-only row, the revoke, and the phone detail chip.
- **Console:** a direct check on port 7547 found only the expected unauthenticated `401` on `/api/auth/me`.

### Overall: FAIL

### Change Requests
1. **Restore the red-first commit order for the schema item (C12, design Decision 3).**
   - Split `321dfd0a3` so that the first commit contains only:
     - the new test in `PipelineScheduleListRoutesSpec.scala` (lines 168-184);
     - `evidence/red-4-schema-source-nextrunat.txt`.
   - The commit after it carries the schema edit in `schemas/pipelines/pipeline-schedule-list-response.schema.json` (the `required` list and `description`). The e2e and tasks changes can go in either commit.
   - The branch is unpushed, so `git reset --soft fcdb0228a..` or an equivalent re-commit is cheap.
   - If the hook refuses the red commit, keep the .txt and say so explicitly in `files-modified.md`, as C12 allows. Do not leave the deviation unstated.

### Non-blocking Suggestions
- `evidence/green-3-rls-new-messages.txt` quotes duplicate-mutation messages from before the `extra`/`missing` refinement. Consider replacing them with a run from the final helper. My re-run gives `extra (leaked): []; missing: []; duplicated: [B owned]`.
- `PipelineScheduleSharedListRlsRoutesSpec.scala:97`: the `should have size 1` after `roles(userA, ...)` is now redundant, because the multiset check already catches a double listing. It is harmless.
