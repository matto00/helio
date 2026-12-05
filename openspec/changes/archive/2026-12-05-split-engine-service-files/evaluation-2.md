## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed head: 73c77b533a247d358da9f17af8c8060fa21568db.
Review base (resolve-review-base.sh, live, exit 0): 1c0faea99256b358fc9abff0b34faad441dd9b58 (origin/main; also the
merge-base, since 9e00c1a39 merged it).

### Phase 1: Spec Review — PASS

- **CR1 resolved.** ticket.md:27 now reads "the 5c group in the wave-5 parent's run evidence (`pending-escalation.md`,
  main checkout)". I found both ids from the Linear parent chain (HEL-1984 -> the wave-5 parent -> the cleanup epic).
  A case-insensitive grep for either id gives 0 hits in `git diff <base>...HEAD`, 0 in `git log --format=%B <base>..HEAD`,
  and 0 in the branch name.
  - Note: the wave-5 parent's id is still in the *contents* of earlier commits on the branch (32d6c4ff6..3aca61a79's
    ticket.md). A squash merge drops it. It does not appear in any surface CR1 named.
- **CR3 resolved.** evidence/e2e-smoke.txt now says 5 spec files / 10 tests for run 1 and 5 / 15 for run 2, which
  matches the listed tests. It drops the hel665/hel666 claim and adds the "Not covered by any e2e run" line naming
  proposal apply, workspace context and authoring (quarantined, real-key only, proved by testFull + bytecode).
  - evidence/test-shards-merged.txt: the broken "JUnit totals" line is gone. It now states "11813 succeeded + 5
    canceled", with the five HELIO_MEASURE assume-gated tests named.
  - line-counts-after.txt now says "Every source file".
- ACs: structure only, no route/JSON/SQL/migration/public-API change. Re-proved in Phase 2 by the bytecode comparison
  against main 1c0faea99 and a whole-backend class-byte comparison. testFull in shards with the same counts: re-run
  myself. scala-quality, schema drift and openspec checks: re-run myself, all clean.
- Every .scala file in the diff is <= 400 lines. The largest are InsightRenderService.scala 383 and
  WorkspaceContextComputations.scala 379. No file grows except the new satellites.
  - docs/live-draft-preview.md stays 802 = base. It is a doc with 2 pointer lines edited, the same ruling as cycle 1.
- Scope: changed files are the 25 .scala files in the five package dirs, docs/live-draft-preview.md (2 pointer lines)
  and the change dir. Nothing else.
- tasks.md: 18/18 ticked.
- CONSTRAINTS C1-C7 honored:
  - C1/C2: bytecode-proved (below).
  - C3: no other sub-wave or HEL-1961 file is touched, and test-suite-weights.tsv only arrives via main.
  - C4: <= 400.
  - C5: the checker is mutation-tested, and I re-did the red runs.
  - C6: shards.
  - C7: the ids are absent.

### Phase 2: Code Review — PASS

Gates I ran myself (only backend/** changed, so the npm lint/format/jest/build gates do not apply):

- **sbt testFull at 73c77b533.** Detached scratch worktree, 6 exact-partition shards (HELIO_TEST_SHARD_COUNT=6), lane
  DB helio_hel1984, -J-Xmx3g, nice 19. Every shard exited 0:
  - shard 0: 146 suites, 1379 succeeded
  - shard 1: 167 suites, 2476 succeeded, 3 canceled
  - shard 2: 171 suites, 2100 succeeded, 2 canceled
  - shard 3: 171 suites, 2044 succeeded
  - shard 4: 171 suites, 1871 succeeded
  - shard 5: 171 suites, 1950 succeeded
  - Total: 997 suites, 11820 succeeded, 5 canceled, 0 failed, 0 aborted. This is identical per shard to the executor's
    test-shards-merged-1c0faea99.txt.
  - The 5 canceled are the HELIO_MEASURE-gated measurement tests: RunPathHeapSpec, DatasetWriteSubmitLatencySpec and
    OutputFilteredMetricMeasurementSpec x3.
- `npm run check:scala-quality`: clean, exit 0. Its 378 soft warnings are the 250-line soft budget, not the ticket's 400
  limit. `npm run check:schemas`: in sync, exit 0. `npm run check:openspec`: clean, exit 0.
- **Unused-import compile.** I compiled main 1c0faea99 and the head, each in a detached scratch worktree with
  `-Wunused:imports -Xmaxwarns 5000` and a fresh localCacheDirectory. Full compiles: 786 and 802 sources.
  - The 25 files report 25 unused selectors, matching unused-import-counts-after.txt. Whole backend: 152 outside these
    files at both main and head, so nothing new outside the diff.
  - I listed all 25 remaining warnings, and every one is a protected category:
    - wildcards: InsightRenderService:21, InsightRenderTypes:3/4/9, PipelineRunExecutor:13,
      PipelineRunSucceededWrites:12/16
    - the implicit `schemaFieldJsonFormat`: PipelineRunSucceededWrites:6
    - class-body imports, repeated verbatim per C2: PipelineProposalService:64, ProposalDryRunOps:11,
      PipelineRunExecutor:42-44, PipelineRunSucceededWrites:44-45, RunExecutorSuccessOps:17-18
- **Prune safety (220d5db9b).**
  - Every changed line in the 25 .scala files is a file-level `import` line. No indented or class-body import changed,
    no non-import line changed, and no wildcard (`._` or `{..., _}`) line was removed.
  - 162 distinct selector names were removed. I grepped src/main for any `implicit (final|lazy|private|protected)*
    (object|val|def|class|var) <name>` declaration and got zero hits. That covers implicit vals, defs, objects, classes
    and implicit conversions brought in by name.
  - `PipelineStepConfigCodec` is a plain object and `parseStaticRows` a plain def. Importing an object's name does not
    import its members' implicits. Scala 2.13.15 has no givens.
- **Bytecode comparison, re-run myself.** I ran the committed bytecode-compare-script.txt over my two compiles. The
  output is byte-identical to evidence/bytecode-compare.txt and to bytecode-compare-merged-1c0faea99.txt:
  - init order, the 46 EC call sites, getLogger counts and 598 non-group classes all equal
  - the same 26 explained residuals
- **Whole-backend raw class bytes** (4660 classes at main, 4674 at head): 0 differing classes outside the five package
  dirs. That covers every route, JSON format, repository, Slick query and caller.
  - Inside them, the only non-group classes whose raw bytes differ are the extracted top-level types: InvalidGraph,
    LaneReferenceError, NodeKey/RootKey/StepKey, SourceReadStats, StepExecutionException, TreeWalkResult,
    InsightRenderConfig, InsightRefreshAccepted, InsightTickPass and PipelineCreateValidationFailure.
  - For TreeWalkResult, InsightRenderConfig$, PipelineCreateValidationFailure and NodeKey, `javap -v` differs only in
    the SourceFile name and LineNumberTable.
  - String constants (prompt text, SQL literals) fall under the group reference multisets, which are equal apart from
    the listed residuals.
- **Verbatim checker, re-run myself** (committed check-split-script.txt + scalamembers-script.txt, base af2a9bbea): RESULT
  clean. The output is identical to check-split-output-merged-1c0faea99.txt apart from the root path in line 1.
  - `git diff af2a9bbea 1c0faea99` over the nine originals is empty, so af2a9bbea is still a valid base.
- **Rule (c) mutations, done myself in a scratch copy:**
  - removing the wildcard `import spray.json._` from PipelineRunExecutor.scala: red, "base import removed but not
    prunable"
  - removing the implicit-bearing `schemaFieldJsonFormat` import from PipelineRunSucceededWrites.scala: red
- **Merge 9e00c1a39:**
  - `git show --cc` has 0 lines, so there is no conflict resolution and no evil-merge edit.
  - `git diff 9e00c1a39^1 9e00c1a39` touches no file in the five package dirs.
  - Main's changes (ApiRoutes wiring, protocol and model splits) are outside the groups and are covered by the
    byte-identity above.
- DRY, readability, modularity, type safety, security and error handling: no logic changed (bytecode-proved). Nothing
  to flag.

Issues: none blocking.

### Phase 3: UI Review — N/A

No trigger matched: no frontend/**, ApiRoutes.scala (in this diff), schemas/** or openspec/specs/** change. No servers
were started.

### Overall: PASS

### Non-blocking Suggestions

- evidence/line-counts-after.txt still shows pre-prune counts, e.g. InProcessPipelineEngine 274 (actual 269),
  PipelineProposalService 188 (actual 184), PipelineRunExecutor 318 (316). It also still says "at the head of this
  branch". Every number overstates, so the <= 400 claim still holds. Regenerate it at the final head, or label it
  pre-prune.
- 15 of the 25 remaining unused selectors are wildcards or class-body imports left dead in originals by the split:
  - PipelineRunExecutor 7 (base 0)
  - PipelineRunSucceededWrites 9 (base 0)
  - InsightRenderService 1 (base 0)

  They were kept by design D1 and cycle-1 CR2's explicit "never remove". A future tidy could prune them under the same
  bytecode proof.
- Follow-up triage (do not file):
  - (a) carried from cycle 1: the quarantined hel665/hel666 leave proposal-apply and workspace-context with no
    runnable e2e coverage;
  - (b) carried from cycle 1: the stale line pointers in docs/live-draft-preview.md;
  - (c) the scala-quality soft budget (250) still flags 11 files of this change. This is informational only; the
    ticket's limit is 400.
