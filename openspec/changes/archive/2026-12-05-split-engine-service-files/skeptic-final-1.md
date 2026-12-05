## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed head: `4ab02881b6c352a59c015c0f88aec981489dabd7`. Diff base resolved live with
`resolve-review-base.sh` (exit 0): `f1c6e869ab658bbb36ca76f451335521143bea3f`, which equals `origin/main`.
Scratch work is under `/home/matt/Development/helio/.concertino/scratch/HEL-1984/skeptic-final/`: tools in `tools/`,
logs in `*.log` / `*.out`. The two detached compare worktrees (base, head) were added there and removed afterwards.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-engine-service-files/HEL-1984`.
- **Scope of the diff** (`git diff --name-status f1c6e869a...HEAD`). It touches 25 backend `src/main` .scala files
  (9 modified originals and 16 new files in the same packages), `docs/live-draft-preview.md` and this change dir.
  It touches no test file and no `backend/project/test-suite-weights.tsv`.
- **Forbidden files (C3).**
  - No file under `services/sources/`, `domain/connectors/`, `SourceReadLimits`, `RunLimits`,
    `PipelineProposalAnalyze`, `DraftPreviewConfig` or `ContentSourceSupport`.
  - The intersection with HEL-1961's file list (`git show --name-only a77d08e0f`) is empty.
  - The only overlap with the 5d branch's diff is `docs/live-draft-preview.md`. See the notes.
- **Line counts (AC 4, C4).** `wc -l` on every added or modified .scala file in the diff: the largest is
  InsightRenderService.scala at 383 lines. Then WorkspaceContextComputations 379, PipelineService 371,
  DashboardAuthoringService 363 and EngineTreeWalkOps 352. All are at or under 400.
- **Ancestor ids.** I read the parent chain from Linear: HEL-1984 → the wave-5 parent → the cleanup epic. Searches for
  both ids came back empty in every place I checked:
  - the branch diff (`+` lines);
  - every commit message in `f1c6e869a..HEAD`;
  - the branch name;
  - the untracked evaluation-*.md and workflow-state.md.

  No PR exists yet (`gh pr list --head ...` is empty).
- **Bytecode identity, re-derived independently.** I did not use the executor's script.
  - **Compiles.** `git worktree add --detach` at f1c6e869a and at 4ab02881b, then `sbt -J-Xmx3g compile` in each.
    The first compile was served from sbt's disk cache. I then forced a real recompile of both (804 sources at head)
    by adding `-Wunused:imports`. The head's 4683 class files from that real compile are sha256-identical to the cached
    output (`head-cached.sha` vs `head-fresh2.sha`, empty diff), so the cache was trustworthy.
  - **Whole-tree raw class bytes.** I compared `base.sha` against `head-fresh2.sha`: 118 class files differ (29 added,
    74 changed, 15 removed). Every one belongs to the nine groups or their new traits, except 22 extracted top-level
    types: InvalidGraph, LaneReferenceError, NodeKey, RootKey, SourceReadStats, StepExecutionException, StepKey,
    TreeWalkResult, InsightRefreshAccepted, InsightRenderConfig, InsightTickPass and PipelineCreateValidationFailure,
    each with its companion.
    - Those 22 are identical under `javap -c -p -constants`. `javap -v` differs only in SourceFile.
    - Every caller, route, JSON protocol, repository and Slick query class is byte-identical.
  - **Per-method comparison** (`tools/methcmp.py`, my own).
    - Method: every method body of each original group (class, companion and nested/anonymous classes) is matched by
      normalised name against the same group plus its new traits. Each body is compared as an ordered instruction
      sequence, which includes every `ldc` string literal (prompt and SQL text) and every external call or field
      reference (implicit arguments included).
    - Normalisations: slots, cp indices and `ldc_w`; group-owned owners; mangled `com$helio$...$$` private names;
      the captured `$this`. Trait forwarders and the `m$` statics are dropped.
    - Result: 735 keys identical. Every remaining difference is one of the following benign categories, each inspected
      with `tools/alldiff.py`:
      - New one-instruction getters for constructor params widened to `private[pkg] val`. I checked 48 of them: each is
        `aload_0; getfield; areturn`.
      - Empty trait `$init$` (a lone `return`) in all 13 def-only traits, and `$deserializeLambda$` per class.
      - An `aconst_null` outer pointer dropped from anonymous PartialFunction constructors. It was already null.
      - Renumbered captured-field suffixes in `applyOrElse` (`pipelineId$6` → `pipelineId$3` and similar).
      - A tail-recursive `loop$1` in EngineTreeWalkOps that gains `checkcast InProcessPipelineEngine; astore_0`. This is
        how scalac compiles tailrec in a self-typed trait.
      - WorkspaceContextService/EntryOps calling `classifySemanticRole`, `sanitizeSampleRows`, `computeColumnStats`,
        `contentFieldNames`, `overflowStructuredFieldNames` and `SampleColumnLimit` through
        `checkcast WorkspaceContextComputations` on the same object.
      - `JoinCandidate$module` and `computeJoinHints$` now owned by WorkspaceContextJoinHints.
    - InsightRenderService: 111/111 methods identical.
  - **Init order.** I compared the host `<init>` putfield/invoke sequences base vs head for all eight hosts. They are
    identical except for inserted `$init$` calls to the new traits (all empty) and mangled-name widenings.
    - The only order change is the three join-hint constants (MaxColumnsPerNameBucket=50, MaxJoinHints=50,
      MinDistinctForFullConfidence=20). They are now set by `WorkspaceContextJoinHints.$init$` before the other
      Computations vals.
    - All of them are `bipush` literals with no cross-references, so the reorder has no observable effect. C2 names this
      as the one sanctioned exception.
  - **Public surface.** `javap -public` of each host and companion, ignoring synthetic `$anonfun`/`$$` members: no
    public method is missing at head.
    - Only `WorkspaceContextComputations.computeJoinHints` moved, to WorkspaceContextJoinHints.
    - Its only implementor in `src/main` and `src/test` is WorkspaceContextService (grep), and it mixes in both traits.
- **Import prune and implicits.** Commit 220d5db9b changes only `import` lines (0 non-import changed lines), and no
  removed line contains `_`, `implicit` or `Implicits`. The per-method comparison above covers every implicit argument
  resolved in the moved and remaining code, and it found no reference change. So the prune changed no implicit
  resolution.
- **Unused-import compile** (`-Wunused:imports -Xmaxwarns 5000`, real compiles).
  - Whole backend: base 164, head 179 warnings. Outside the PR's files the counts are equal (154/154), and so are the
    file lists.
  - The PR's files have 25 warnings, against 10 at base in the originals (WorkspaceContextService 9,
    PipelineProposalService 1). Every one of the 25 is a wildcard, the implicit `schemaFieldJsonFormat`, or a class-body
    import. See the notes.
- **testFull, re-run by me.** I ran 6 shards (`HELIO_TEST_SHARD_COUNT=6`) on `helio_hel1984` in the detached head
  worktree, sbt `-J-Xmx3g`, nice 19, one shard at a time, each exiting 0:

  | Shard | Suites | Succeeded | Failed | Canceled |
  |---|---|---|---|---|
  | 0 | 147 | 1388 | 0 | 0 |
  | 1 | 168 | 2477 | 0 | 3 |
  | 2 | 172 | 2098 | 0 | 4 |
  | 3 | 172 | 2057 | 0 | 0 |
  | 4 | 172 | 1882 | 0 | 0 |
  | 5 | 172 | 1966 | 0 | 0 |
  | Total | 1003 | 11868 | 0 | 7 |

  - These match the executor's claim and `test-shards-merged-f1c6e869a.txt` shard for shard.
  - No test source is in the diff, so the test set is the base's, and the "same test count" AC holds by construction.
- **Gates.**
  - `npm run check:scala-quality`: clean, exit 0. Its 378 warnings are the soft 250-line budget.
  - `npm run check:schemas`: in sync. `npm run check:openspec`: clean.
  - `prettier --check` on `docs/live-draft-preview.md` and the change-dir .md files: clean.
- **docs/live-draft-preview.md.** Two pointer updates (lines 53 and 217) re-point to `EngineSourceLoadOps.scala:17,23`
  and `loadRowsWithStats`. They are accurate for the moved code.
- **e2e smoke (AC 3).** I did not re-run it. The evidence (`e2e-smoke.txt`) shows 25/25 passing at merged head
  f6c06f5a0. Since then the PR's own code changed only by the import prune. That prune is shown bytecode-neutral above,
  and every class outside the groups is byte-identical. I accept the e2e evidence on that basis.
- **Debugging law.** Not applicable: this is a structure-only split, not a bug fix.
- **UI review.** Not applicable: no `frontend/**` change. No servers were started.

### Acceptance criteria trace

1. Before and after line counts are recorded in `evidence/line-counts-before.txt` and `line-counts-after.txt`. The
   after counts match my `wc -l`. Putting them in the PR body is the orchestrator's delivery step.
2. Split into cohesive units with no behaviour change, and routes, JSON, SQL, public API and migrations unchanged:
   proved by the whole-tree class bytes, the per-method instruction-sequence equality including string literals, and
   the public-surface comparison above. No migration or schema file is in the diff.
3. testFull with the same count, plus scala-quality, schema-drift and e2e smoke: re-run as above (e2e by evidence).
4. Every created or touched file is at or under ~400 lines: the maximum is 383.

### Verdict: CONFIRM

### Non-blocking notes

- **Unused imports this PR leaves behind.** A compile with `-Wunused:imports` reports these in the PR's files (head
  line numbers). Removing them cannot change bytecode, and the repo has no unused-import lint (154 more exist
  elsewhere). The cycle-1 evaluation also told the executor to keep class-body imports, wildcards and implicits, so
  they are not blocking here. They are cheap to drop in a fold-in if the orchestrator wants:
  - Class-body imports in the host classes that are now dead:
    - `PipelineRunExecutor.scala:44`: `import succeeded.onUnblockedRunSuccess`, unused as a whole line.
    - `PipelineRunExecutor.scala:42-43`: 2 of the 3 `support.{...}` selectors and 3 of the 5 `terminal.{...}`
      selectors.
    - `PipelineRunSucceededWrites.scala:44-45`: both whole lines.
    - `PipelineProposalService.scala:64`: `import PipelineProposalService._`.
  - Selectors in the new files:
    - `ProposalDryRunOps.scala:11`.
    - `RunExecutorSuccessOps.scala:17-18`: 3 selectors copied verbatim per D1 (a).
  - Wildcards that became unused after the move:
    - `InsightRenderService.scala:21` (`scala.concurrent.duration._`);
    - `InsightRenderTypes.scala:3/4/9`;
    - `PipelineRunExecutor.scala:13` (`spray.json._`);
    - `PipelineRunSucceededWrites.scala:12/16`.
  - The import `schemaFieldJsonFormat` at `PipelineRunSucceededWrites.scala:6`.
- **Merge interaction with 5d.** The 5d branch also edits `docs/live-draft-preview.md`, in the same "Source row caps"
  paragraph (its lines 51, 55 and 57 against this PR's line 53). Whichever PR merges second will probably need a small
  textual conflict resolution there.
- **Pointer drift in test comments.** The pointers in test comments the executor recorded as stale (hit-list items 5–7
  and 10) remain stale. They are test-only comments and intentionally untouched (D6).
- **Gate defect check (CON-160).** No report I drilled into discloses unsound evidence mtimes, and nothing in this
  verdict rests on mtime ordering. All evidence above is content-based: sha256 lists, javap sequences and test counts.
