## Evaluation Report — Cycle 2, post-merge re-check (evaluation-3.md)

Reviewed head: 69b7b035def1c8b9cc57c38199986bab43a0bd6b (merge of origin/main 27c2ad0d8 into the branch).
Diff base, resolved live with `resolve-review-base.sh`: exit 0, 27c2ad0d8fbf39e918068bb530b792dfddbc9274 (= origin/main).
Scratch: /home/matt/Development/helio/.concertino/scratch/HEL-1984/eval3/

### Phase 1: Spec Review — PASS
Issues: none. This is a re-check: the ACs, tasks and constraints were verified in evaluation-2.md and skeptic-final-1.md.
I re-verified that the history after those reviews adds no content change.

- **Squash.** `git diff 4ab02881b 07e5cae93` touches one path: `openspec/changes/split-engine-service-files/files-modified.md` (+31).
  `a010f4b37^{tree}` and `07e5cae93^{tree}` are the same tree (ecf3a6c11d9d...), so the squash is lossless.
- **Archive 5f4c4df24.** 50 R100 renames into `openspec/changes/archive/2026-12-05-split-engine-service-files/`, D `files-modified.md`,
  and A `evaluation-1.md`, `evaluation-2.md` and `skeptic-final-1.md`. Nothing else changed, so it is a pure move.
- **Merge 69b7b035d.**
  - The branch's own changes are preserved. `git diff f1c6e869a 5f4c4df24` and `git diff 27c2ad0d8 69b7b035d` list the same 79 paths,
    with identical +/- lines per path.
  - Main's changes arrived intact. `git diff f1c6e869a 27c2ad0d8` and `git diff 5f4c4df24 69b7b035d` list the same 44 paths, with identical +/- lines per path.
  - The only overlapping path is `docs/live-draft-preview.md`. `git show --cc` is one hunk, and every line in it comes from exactly one parent,
    so there is no evil-merge edit.
- **Forbidden ids.** The wave-5 parent and the cleanup epic were taken from the Linear parent chain of HEL-1984.
  Neither id appears in `git diff 27c2ad0d8...HEAD`, in the commit messages since f1c6e869a (merge message included), or in the branch name.
  Every count is 0.

### Phase 2: Code Review — PASS
Issues: none.

- **Compile.** `sbt -J-Xmx3g Test/compile` at the head succeeded, main and test sources.
- **Verbatim checker.** The committed check-split-script.txt and scalamembers-script.txt were run against the head: exit 0, `RESULT: clean (no findings)`.
  The output matches evidence/check-split-output-merged-f1c6e869a.txt except line 1 (the root path).
  The base af2a9bbea is still valid: `git diff af2a9bbea 27c2ad0d8` over the nine original files is empty, and the merge touches no file in
  domain/engine or services/{pipelines,workspace,proposals,insights}.
- **Bytecode comparison.** I compiled origin/main 27c2ad0d8 in a detached scratch worktree, which was removed afterward.
  `git worktree list` shows no straggler. I ran the committed bytecode-compare-script.txt on main vs head.
  - The output is byte-identical to evidence/bytecode-compare-merged-f1c6e869a.txt.
  - Against evidence/bytecode-compare.txt the only delta is line 1. The InProcessPipelineEngine external refs read "base 1992 after 1992"
    instead of "1990 / 1990". The change is equal on both sides and is the already-documented f1c6e869a SourceReadLimits effect.
  - The residual lists, init order, EC call sites and getLogger counts are unchanged.
- **Whole-backend raw class bytes.** Main has 4679 classes and the head 4693 (+14, the same delta as eval-2's 4660/4674).
  - Outside the five package dirs: 0 classes differ, 0 exist only at the head and 0 exist only in main.
    That covers the restructured services/sources classes 5d introduced.
  - The 15 main-only classes are all renumbered or relocated group members (anonfun classes and WorkspaceContextComputations$JoinCandidate),
    and the group comparison above covers them.
- **File size.** Every one of the 25 .scala files in `git diff 27c2ad0d8...HEAD` is at or under 400 lines. The largest is 383.
- **sbt testFull.** I ran 6 exact-partition shards (HELIO_TEST_SHARD_COUNT=6) on the lane DB helio_hel1984, with -J-Xmx3g and nice 19:
  ```
  shard 0: suites 147, succeeded 1388, failed 0, canceled 0, aborted 0, exit 0, 244 s
  shard 1: suites 168, succeeded 2477, failed 0, canceled 3, aborted 0, exit 0, 234 s
  shard 2: suites 172, succeeded 2098, failed 0, canceled 4, aborted 0, exit 0, 226 s
  shard 3: suites 172, succeeded 2057, failed 0, canceled 0, aborted 0, exit 0, 251 s
  shard 4: suites 172, succeeded 1882, failed 0, canceled 0, aborted 0, exit 0, 304 s
  shard 5: suites 172, succeeded 1966, failed 0, canceled 0, aborted 0, exit 0, 252 s
  total:   suites 1003, succeeded 11868, failed 0, canceled 7, aborted 0
  ```
  These totals are identical per shard to evidence/test-shards-merged-f1c6e869a.txt. The 7 canceled tests are the same documented opt-in and env-gated
  measurement tests. 5d added no test outcomes. No flake was needed to explain anything.
- **docs/live-draft-preview.md "Source row caps".** The paragraph reads coherently.
  - 5d's pointers resolve at the head:
    - `DataSourceService.scala:77` is `staticMaxRows`.
    - `DataSourceService.scala:300` is `DatasetMaxRows = 500`.
    - `SourceRefreshPreviewOps.scala:80,93` are `previewSql`/`previewRest`.
    - `DataSourcePreviewOps.scala:14-26` is `preview`, clamped to 500, csv/dataset only.
  - This branch's pointer `EngineSourceLoadOps.scala:17,23` resolves to `loadRows`/`loadRowsWithStats`.
  - The two sides edit different lines of the same bullet and sit together without contradiction.

### Phase 3: UI Review — N/A
No frontend/**, ApiRoutes.scala, schemas/** or openspec/specs/** change in this branch's diff. It is backend structure, an archived change dir and a docs file.

### Overall: PASS

### Non-blocking Suggestions
- docs/live-draft-preview.md:52 still names `MaxRunRows`, and no symbol of that name exists in backend/src/main (grep: 0 hits). The cap is now `SourceReadLimits.rowCap`.
  The name predates this branch: the base text already used it, and the earlier gates accepted it. It is a candidate for a docs tidy.
