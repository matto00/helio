## Evaluation Report — Cycle 2 (evaluation-2.md)

This review covers HEAD `474c90e31b080dfa63474077cbbdc6606b6c5529`, diffed against the live base
`8969f98fea5a28c3f74cb8ef3b98adf093f9a74e`. The new commit since cycle 1 is `474c90e31`.
`git diff 1ee4826fb..HEAD` changes no file under `backend/src/main` and no non-test file under `frontend/src`.
The production code is therefore identical to what cycle 1 reviewed and gated.

### Phase 1: Spec Review — PASS

I checked cycle 1's change requests against the tree.

- **CR1, plain REST guards (task 2.8): resolved.**
  - `backend/src/test/scala/com/helio/services/sources/PlainRestEditGuardSpec.scala` is new and labelled `GUARD`. It runs a connectorId source on the harness's real connector repository and checks two edits:
    - a rowCap-only edit gives audit `changedKeys == Vector("rowCap")` and `log.size == 0`;
    - an endpoint-only edit gives `changedKeys == Vector("endpoint")`, stores `/named`, and `log.size == 1`.
  - Both read the audit metadata the same way the Sheets spec does.
  - **I ran a mutation of my own, different from the executor's.** In a throwaway `git worktree add --detach` of HEAD (since removed), I changed `SourceConfigEditService.scala:93` (the plain REST branch) to pass `changed.filterNot(_ == "endpoint")`. I applied it with `git apply`; the patch is at `.concertino/scratch/HEL-2227/eval2-mutation-endpoint.patch`.
  - Result: `PlainRestEditGuardSpec` went 1 succeeded, 1 failed. The endpoint-only guard failed with `Vector() was not equal to Vector("endpoint") (PlainRestEditGuardSpec.scala:56)`. The runner output is in `.concertino/scratch/HEL-2227/eval1/eval2-mutation-endpoint.txt`.
  - Cycle 1's point that nothing pinned plain REST `changedKeys` is closed: the guard is sensitive to a dropped key, and `mutation-5` and `mutation-6` show it is also sensitive to an added key.
- **CR2, inline-root create and proposal apply guards: resolved.**
  - `backend/src/test/scala/com/helio/services/pipelines/SheetsRootWritePathsGuardSpec.scala` is new and labelled `GUARD`. It covers two writes:
    - `pipelineService.create` with an inline root;
    - `PipelineProposalService.apply`.
  - In both, the root carries a stale endpoint, and the stored row ends up with the endpoint derived from the parameters.
  - `mutation-7-validate-rest-create.txt` bypasses the create-side derivation at `SourceService.scala:151`. Under it, exactly these 2 guards and the create/dry-run guard go red (3 failed, 12 succeeded), as `mutations.md` says.
- **Every task item now matches the implementation.** No scope creep. The `CONSTRAINTS` list in `workflow-state.md` is empty.

### Phase 2: Code Review — PASS

I re-ran the gates fresh in `WORKTREE_PATH` on `474c90e31`. Outputs are in `.concertino/scratch/HEL-2227/eval1/`.

| Gate | Result |
| --- | --- |
| eslint on the changed files | 0 |
| `format:check` | 0 |
| `typecheck` | 0 |
| `check:scala-quality` | clean |
| `npm test`, root | 140/140 suites |
| `npm test`, frontend | 1374/1374 suites, 13753 tests, 0 failed |
| `npm --prefix frontend run build` | 0 |
| Backend shard `com.helio.services.sources.*` (includes `PlainRestEditGuardSpec`) | 69 suites, 683 passed, 0 failed |
| Backend shard `com.helio.services.pipelines.*` (includes `SheetsRootWritePathsGuardSpec`) | 137 suites, 990 passed, 0 failed |

- Command form for the backend shards: `nice -n 19 sbt -J-Xmx3g` with `HELIO_TEST_JVM_XMX=2g`.
- Root `npm run lint` still fails only on the gitignored, rendered `scripts/concertino/**/*.cjs` (CON-313), not on this diff.
- I did not re-run the other backend shards. The commit touches only test files under `services/sources` and `services/pipelines`, plus the shared `SheetsDerivationFixture`, whose users all live in those two packages. Production code is unchanged since cycle 1's full 1323-suite green run.

Cycle 1's file-length and evidence requests:

- **CR3, file length: resolved.** `frontend/src/test/renderWithStore.tsx` is now 388 lines; the preload types moved to `renderWithStoreSourceTypes.ts` (24 lines). The move is behaviour-preserving: only type declarations moved. No file the PR creates or grows is over 400 lines (`wc -l` over every changed file).
- **CR4, mutation evidence: resolved.**
  - `evidence/mutations.md` names the file, line, mutation and red result for mutations 1 through 7.
  - The red counts it states match the runner files: mutations 5 and 6 each have 1 failed, and mutation 7 has 3 failed.
- **Skipped hooks (CON-185):** `474c90e31` was committed with `--no-verify`. The commit message discloses this and the reason (CON-313 eslint). My gate run above covers the content.
- **Cycle 1 nit fixed:** the `SheetsDerivationFixture.scala` braces import is cleaned up.

### Phase 3: UI Review — PASS

- No UI file changed since cycle 1; only test helpers changed. Cycle 1's live UI review therefore still stands. That covered:
  - the e2e range edit against the real backend on 7659/10566 with the lane DB and the flag on;
  - the light and dark screenshots, persisted at `.concertino/runs/HEL-2227/evidence/e2e-evidence/HEL-2227/`;
  - the HEL-2225, HEL-514 and HEL-2216 e2e specs, all green.
- The full jest run above (13753 tests) re-covers the Sheets form tests on the new head.
- I started no server this cycle.

### Overall: PASS

### Non-blocking Suggestions
- The branch is based on `8969f98fe`. Main has moved since (HEL-2215, HEL-2218, HEL-2222, HEL-2225 merges). Merge from main before the final gate, as the brief requires, and re-check that `SourceService.scala` and `SourceConfigEditService.scala` merge cleanly.
- Carried from cycle 1, both still optional:
  - a test for `SheetsRequestDerivation.lookup`'s non-UUID branch;
  - a test for analyze-proposal failing closed when `sourceService` is null.
- `EditSourceSettings.test.tsx` still declares `connectorsStatus` as a plain `string` and casts it with `as never`. Typing the parameter as the status union would remove the cast.
