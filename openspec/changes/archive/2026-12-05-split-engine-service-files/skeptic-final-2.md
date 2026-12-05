## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed head: 69b7b035def1c8b9cc57c38199986bab43a0bd6b (merge of origin/main 27c2ad0d8 into the branch). This is a cold re-run.
Every claim below was re-derived from the repository, fresh builds and fresh test runs. evaluation-3.md was read only as a list of claims.
Scratch: /home/matt/Development/helio/.concertino/scratch/HEL-1984/skeptic2/

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-engine-service-files/HEL-1984`.
- **Diff base, resolved live.** `resolve-review-base.sh "$W" main origin` gave exit 0 and 27c2ad0d8fbf39e918068bb530b792dfddbc9274, which equals `git rev-parse origin/main`.
- **History claims.**
  - `a010f4b37^{tree}` and `07e5cae93^{tree}` are both ecf3a6c11d9d..., so the squash is lossless.
  - `git diff --stat 4ab02881b 5f4c4df24 -- backend docs` is empty. The pre-merge code is exactly the code skeptic-final-1 confirmed.
    The only differences are under openspec/ (the archive move).
  - `git show --cc 69b7b035d` has one combined hunk, in docs/live-draft-preview.md, and every line in it comes from exactly one parent.
    There is no evil-merge edit.
  - `git diff f1c6e869a 5f4c4df24 -- backend docs` and `git diff 27c2ad0d8 HEAD -- backend docs` differ only in the docs hunk's index line and in 5d's three pointer lines.
    The branch's own code delta is preserved exactly.
- **Bytecode, compiled by me.** I made three detached scratch worktrees: base 27c2ad0d8, pre-merge 5f4c4df24 and head 69b7b035d.
  Each ran `nice -n 19 sbt -J-Xmx3g -batch Compile/compile` with exit 0. The sbt 2 disk cache served the outputs, which are keyed on input content.
  I then compared the SHA-256 of every .class file, splitting them into classes outside and inside the five split package dirs
  (domain/engine, services/{pipelines,workspace,proposals,insights}):
  - base vs head, outside the dirs: 4008 vs 4008 classes, 0 only-base, 0 only-head, **0 differ**.
    That includes every class of 5d's restructured services/sources. Every caller of the split classes outside those dirs is byte-identical.
  - **pre-merge vs head, inside the dirs: 685 vs 685 classes, 0 differ.** This settles the question about 5d interaction.
    The merge changed not one byte of this branch's split code. There is no implicit-resolution or overload change from 5d moving
    SourceService/DataSourceService methods into traits: any such change would show here as different bytecode.
    Outside the dirs, pre vs head differs only in services/sources classes (5d's own split), as expected.
  - base vs head, inside the dirs: 74 differ, 15 only-base and 29 only-head. That is the split itself.
    I checked the API surface with `javap -public` and `-protected` over all 539 named classes common to both builds.
    Every removed member is one of three things:
    - a compiler-synthetic member (`$anonfun$`, `$deserializeLambda$`, `$init$`);
    - a name-mangled private accessor (`com$helio$...$$x`);
    - `WorkspaceContextComputations.computeJoinHints`, which is `private[services]` in source. It moved to `WorkspaceContextJoinHints`,
      a parent trait that `WorkspaceContextComputations` now extends, so it is still inherited by `WorkspaceContextService`.
    No public member was lost. The only base-only named class is `WorkspaceContextComputations$JoinCandidate`, which was
    `private final case class` at base (line 408) and is relocated, still private, to `WorkspaceContextJoinHints`.
  - All three scratch worktrees were removed with `git worktree remove`. `git worktree list | grep -c skeptic2` gives 0.
- **sbt testFull at head.** I ran it in the fresh head worktree: 6 exact-partition shards (`HELIO_TEST_SHARD_COUNT=6`), lane DB helio_hel1984,
  `-J-Xmx3g`, `nice -n 19`, each under the timeout:
  ```
  shard 0: Suites 147 / succeeded 1388, failed 0, canceled 0 / exit=0 242 s
  shard 1: Suites 168 / succeeded 2477, failed 0, canceled 3 / exit=0 235 s
  shard 2: Suites 172 / succeeded 2098, failed 0, canceled 4 / exit=0 226 s
  shard 3: Suites 172 / succeeded 2057, failed 0, canceled 0 / exit=0 250 s
  shard 4: Suites 172 / succeeded 1882, failed 0, canceled 0 / exit=0 304 s
  shard 5: Suites 172 / succeeded 1966, failed 0, canceled 0 / exit=0 253 s
  total:   Suites 1003 / succeeded 11868, failed 0, canceled 7, aborted 0
  ```
  - All 7 canceled tests are opt-in measurement tests. Five are gated by `HELIO_MEASURE`, and one each by an evidence-path variable and a gated proxy timing
    (the `!!! CANCELED !!!` lines in the shard logs).
  - No known flake fired.
  - `git diff --name-only 27c2ad0d8...HEAD -- backend/src/test` returns 0 files, so the test set is main's own.
- **Other checks at head.**
  - `node scripts/check-scala-quality.mjs` gave exit 0, `clean`. Its soft warnings are pre-existing test-file budgets.
  - `node scripts/check-schema-drift.mjs` gave exit 0.
- **File length.** I measured all 25 .scala files in `git diff 27c2ad0d8...HEAD`. The largest is InsightRenderService.scala at 383 lines, so every file is at or under 400.
- **Forbidden files.**
  - No path in the branch's non-openspec diff matches services/sources, domain/connectors, SourceReadLimits, RunLimits,
    PipelineProposalAnalyze, DraftPreviewConfig, persistence/, api/ or domain/model.
  - The branch diff shares no file with the commits of HEL-1961 (a77d08e0f) or HEL-1963 (f1c6e869a).
  - Against the sibling sub-wave commits (bbf7e3311, 1c0faea99, 27c2ad0d8), the only shared file is docs/live-draft-preview.md.
    That is the expected paragraph, covered below.
- **Forbidden ids.** I took the parent chain from Linear: HEL-1984, then the wave-5 parent, then the cleanup epic.
  I grepped for each id, and for its bare number, in:
  - the three-dot diff;
  - the two-dot diff;
  - the commit messages in f1c6e869a..HEAD;
  - the branch name;
  - the untracked evaluation-3.md.
  Every count is 0. Neither id is written in this report.
- **Merged docs paragraph** (docs/live-draft-preview.md, "Source row caps"). I checked each pointer at the head:
  - `DataSourceService.scala:77` is `staticMaxRows`.
  - `:300` is `DatasetMaxRows: Int = 500`.
  - `SourceRefreshPreviewOps.scala:80,93` are `previewSql`/`previewRest`, mixed into SourceService at line 52.
  - `DataSourcePreviewOps.scala:14-26` is `preview`, clamped `math.min(500, limit)`, csv/dataset only, mixed in at DataSourceService:73.
  - This branch's `EngineSourceLoadOps.scala:17,23` is `loadRows`/`loadRowsWithStats`. The base pointer `:660,672` sat on the same area.

  The two parents edit different lines of one bullet and do not contradict each other.

### Verdict: CONFIRM

The merged head is behaviour-preserving and ready to deliver:
- No class outside the split dirs changed against main.
- The merge left the split classes byte-identical to the code confirmed in round 1.
- The full test suite passes with the same totals.
- No forbidden file or id is present.

### Non-blocking notes

- docs/live-draft-preview.md:52 still names `MaxRunRows`, but no such symbol exists in backend/src/main. The cap is now `SourceReadLimits.rowCap`.
  The wording predates this branch, so this is a docs tidy and not a defect here.
- The bare `InProcessPipelineEngine.scala` pointer, which has no line number, sits next to the new `EngineSourceLoadOps.scala:17,23` pointer. It is harmless but adds little.
- The sbt disk cache served every compile. That is fine because the cache is content-keyed, and the pre-merge and head inputs differ, so they are separate entries.
