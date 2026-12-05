## Context

Nine production files over the ~400-line limit, 5,063 lines at af2a9bbea (re-measured at Setup; base unchanged).
Three of them sit on the pipeline run path (`InProcessPipelineEngine`, `PipelineRunExecutor`,
`PipelineRunSucceededWrites`), whose tests are timing-sensitive (large-read permits, heartbeats, first-terminal-write
wins, the writes chain). Four build prompt text sent to a model (`PipelineProposalService`, `DashboardAuthoringService`,
`InsightRenderService`, `WorkspaceContext*`). Sub-wave 5a (HEL-1982, PR #1371) split six repositories with the same
discipline and proof; this design reuses its method. Scala 2.13.15.

Structure at the base (from the definition outline; the executor records exact line ranges):

| File | Lines | Shape |
|---|---|---|
| `domain/engine/InProcessPipelineEngine.scala` | 1010 | top-level types (`StepExecutionException`+companion, `SourceReadStats`, `InvalidGraph`, `LaneReferenceError`, `NodeKey`/`RootKey`/`StepKey`, `TreeWalkResult`) 40-110; companion object 111-197; class 198-1010: `execute`/`executeWithStepCounts`/`evalOneStep` (226-355), `structuralRank` + `executeTree` (356-664, `executeTree` alone ~258 lines of nested defs), `loadRows`/`loadRowsWithStats` (674-858), `makeContext` and the CSV/text/PDF/image loaders (859-1010) |
| `services/pipelines/PipelineProposalService.scala` | 711 | class: validate/dry-run (94-203), apply/resolve roots (204-245), structural validation (246-429), source resolution (430-549), rollback/create/finish (550-678); companion 679-711 |
| `services/workspace/WorkspaceContextComputations.scala` | 538 | trait (mixed into `WorkspaceContextService`): constants, name/role classification, sample sanitising, column stats (to ~407), join hints (408-538) |
| `services/pipelines/PipelineRunExecutor.scala` | 526 | class: admission (`runPipeline`/`executeRun`, 48-228), walk (`runAdmitted`, post-walk budget, 229-319), success path (`executeRunSuccess`/`onRunSuccess`/`lateFinisher`/`runState`/`unblockedChain`/`applyPendingWriteBacks`, 320-526) |
| `services/workspace/WorkspaceContextService.scala` | 509 | class: `assemble` (121-209), agent/connector sections (210-273), pipeline entries (274-369), data source/type entries (370-459), dashboard entries (460-509) |
| `services/pipelines/PipelineService.scala` | 475 | facade class 37-300 (delegating to existing helper classes), companion 303-475 (address helpers, DB error classification, lane-reference validation, trunk anchor, descendants) |
| `services/proposals/DashboardAuthoringService.scala` | 471 | class: buffered/streaming start + continue (87-260), grounding (261-313), attempt/repair (314-365), streaming attempt/repair (366-471) |
| `services/pipelines/PipelineRunSucceededWrites.scala` | 422 | class: `onUnblockedRunSuccess` with a nested `writesChain` (64-378, one method ~315 lines), terminal-write guard, binary-ref extraction (379-422) |
| `services/insights/InsightRenderService.scala` | 401 | top-level `InsightRenderConfig`, `InsightRefreshAccepted`, `InsightTickPass` (28-49); class 50-368; companion 369-401 |

## Goals / Non-Goals

**Goals:** every one of the nine files, and every file this change creates or touches, at or under ~400 lines; no
behaviour change, proved mechanically; no call site outside the split files changes unless unavoidable (then updated in
this PR and listed).

**Non-Goals:** any fix (a defect found becomes a follow-up triage escalation); splitting a single method body by
rewriting it; touching other sub-waves' files or HEL-1961's files; test restructuring; `test-suite-weights.tsv`.

## Decisions

### D1. Mechanism: verbatim member moves into same-package mixin traits (class) or helper objects (pure functions)

For a class, cohesive groups of members move into package-private traits in the same package, self-typed on the class
(`private[pkg] trait XOps { this: X => ... }`), and the class mixes them in (`final class X(...) extends AOps with
BOps`). Mixins, not delegation, keep `this` the same object, so test subclasses/spies that override a member still
intercept every internal call, and calls between moved members keep their dispatch. For companion-object members that
are pure functions (e.g. `PipelineService`'s companion helpers), a `private[pkg] object` in a new file with the
companion forwarding is acceptable only if every external caller keeps the same reference; otherwise move the callers'
reference in the same PR and list it. Alternative considered: delegate helper classes with explicit constructor
dependencies (the pattern `PipelineService` already uses). Rejected as the default because it changes `this`, needs
rewritten call bodies, and loses override interception; allowed only where a group already has no reference to
instance state and the executor shows it.

**Imports.** Five classes have class-body imports (`PipelineProposalService.scala:68 import PipelineProposalService._`;
`PipelineRunExecutor.scala:44-46` from constructor params `support`/`terminal`/`succeeded`;
`PipelineRunSucceededWrites.scala:51-52` from `support`/`terminal`; `PipelineService.scala:96 import support.{...}` from
the class `private val support`; `InsightRenderService.scala:72 import InsightRenderService._`). Rules:
(a) a trait body's first statements are exactly the class-body import line(s) of its base class that the moved members
need, copied verbatim; never hoisted to file level, never new;
(b) a member imported from (a constructor param or a class `private val`) becomes `private[pkg] val` so it is a stable
path through the self-type, listed in evidence (the `val` itself stays in the class at its original position);
(c) a new file's file-level imports are a subset of the base file's import lines (non-implicit selectors may be pruned;
wildcard and implicit-bearing imports are never removed, never added).
The verbatim checker (D5.1) verifies (a) and (c).

**`protected` members.** `WorkspaceContextService.scala:417` (in the data-source/type entry builders) uses
`contentFieldNames`, `overflowStructuredFieldNames` and `SampleColumnLimit`, `protected` in
`WorkspaceContextComputations`. A trait self-typed on `WorkspaceContextService` cannot see them. Decision: widen those
three from `protected` to `protected[workspace]` (Scala 2 qualified protected: still visible to subclasses, now also
to the package), listed in evidence. Rejected: making the new trait extend `WorkspaceContextComputations` (it would
change the linearization and the trait-initialisation sequence of `WorkspaceContextService`).

**`PipelineService` companion.** The companion's `private val log = LoggerFactory.getLogger(getClass)` stays in
`object PipelineService` and keeps its logger name (`...PipelineService$`). Decision: move only the log-free helpers
(`validateLaneReference`, `resolveRootTrunkAnchor`, `descendantStepIds`, with scaladoc) into a trait the companion mixes
in, `object PipelineService extends PipelineServiceLaneChecks` (the trait file declares `private[pipelines] trait`; it
holds only `def`s), so all `PipelineService.x` references stay unchanged with no forwarders. `classifyDbError` and
`classifyPsqlException` stay in the companion. No new `getLogger` call is introduced anywhere in this change; the
external-reference comparison must show zero added `LoggerFactory.getLogger` sites.

Top-level types defined beside a class (`InProcessPipelineEngine.scala` 40-110, `InsightRenderService.scala` 28-49)
move verbatim to their own file(s) in the same package (same FQN, no importer change). A Scala companion object must
stay in its class's file; its members may move only as in the previous paragraph.

### D2. Init order and ExecutionContext are preserved by rule, then proved by bytecode

- Traits hold only `def`s (and `private[pkg]` type aliases/case classes that have no initializer side effects). Every
  `val`, `lazy val`, `var` and nested `object` member of a class or object (companions included, e.g.
  `PipelineService.log`) stays in its class/object body in its original relative order. **The one exception:**
  `WorkspaceContextComputations` is itself a trait of constants and defs; the three constants read only by the
  join-hint code (`MaxColumnsPerNameBucket`, `MaxJoinHints`, `MinDistinctForFullConfidence`) move with it into the
  parent trait `WorkspaceContextJoinHints` that `WorkspaceContextComputations` extends. They are typed non-`final` vals,
  so they are trait-initialised fields (not inlined constants): the proof is the `$init$` comparison below (each is
  assigned the same literal, none reads another trait's field, and no def in either trait is called during
  initialisation). No moved `val` may become forward-referenced.
- An implicit `ExecutionContext` (or `Materializer`, `ActorSystem`) a moved member needs is reached through the
  self-type exactly as before: no trait declares a new implicit, imports `ExecutionContext.Implicits.global` or
  `parasitic`, or adds an `implicit` parameter. Constructor params a trait needs become `private[pkg] val` (no call
  site change).
- Proof (the PR states it): for every class in the touched packages, compare the base and head compiled classes with
  `javap -c -p`: the multiset of external references (method/field refs, string constants, invokedynamic bootstrap
  targets) per original class (summed over the class and its new traits/objects) is identical apart from listed,
  explained residuals (trait forwarders, `$init$`, lambda deserialization bootstraps, lambdas now capturing `this`). The
  executor additionally shows, for each original class, that the constructor body's field-initialisation sequence
  (`putfield` order in `<init>`) is identical, and that every `Future` combinator call site resolves the same
  `ExecutionContext` field/getter as at the base. `DashboardAuthoringService` builds local
  `MdcPropagatingExecutionContext(ec, ...)` implicits next to the class `ec`; those call sites are listed explicitly
  with the EC each resolves before and after. String constants being an equal multiset proves prompt and log text
  byte-identical; zero added `LoggerFactory.getLogger` sites proves logger categories unchanged.

### D3. Large single methods are not rewritten

`executeTree` (~258 lines) and `onUnblockedRunSuccess` (~315 lines) close over many locals; splitting them would need
body edits. They move whole, verbatim, into their own trait file (each file then under 400). If a file still cannot get
under ~400 lines without editing a method body, the executor escalates rather than rewrite it.

### D4. Proposed grouping (executor may refine; final grouping and line ranges recorded in evidence)

- `InProcessPipelineEngine`: top-level types to `PipelineEngineTypes.scala` (or one file per cohesive pair); class
  keeps constructor, vals, `withRowCap`, `execute`/`executeWithStepCounts`/`evalOneStep`, `makeContext`; traits
  `EngineTreeWalkOps` (`structuralRank`, `executeTree`, `requiredConfigProblems`), `EngineSourceLoadOps`
  (`loadRows`, `loadRowsWithStats`), `EngineFileParseOps` (text/PDF/image/CSV loaders, `parseCsvLine`).
- `PipelineProposalService`: traits for proposal validation (structure/steps/outputs/source selectors/REST config),
  source resolution (`resolve*`, `handleInlineCreated`, `inlineName`), and create/finish/rollback; companion stays.
- `WorkspaceContextComputations`: join-hint computation moves to a parent trait (`WorkspaceContextJoinHints`) it
  extends, with the constants it reads (D2 rule); column stats/classification stay.
- `PipelineRunExecutor`: success path (`executeRunSuccess` … `applyPendingWriteBacks`) to a trait.
- `WorkspaceContextService`: pipeline entries and data source/type/dashboard entry builders to traits.
- `PipelineService`: the log-free companion helpers to `PipelineServiceLaneChecks` mixed into the companion (D1);
  the class facade itself stays.
- `DashboardAuthoringService`: streaming attempt/repair to a trait.
- `PipelineRunSucceededWrites`: binary-ref extraction (`extractBinaryRefs`, `isBinaryRefShape`) stays in
  `PipelineRunSucceededWrites.scala` (5a's `PipelineStepRepository.scala:1178` cites it there, and that file is not
  ours to edit); `onUnblockedRunSuccess` moves whole (D3) to a trait, or another split that keeps binary-ref extraction
  in the original file; each file under 400.
- `InsightRenderService`: top-level config/trait types to their own file.

### D5. Proof of no behaviour change

1. **Verbatim checker**, written and mutation-tested before any split commit (red runs committed as `.txt`, C12): every
   base member (with its scaladoc) appears exactly once after the split, byte-identical apart from listed modifier
   widenings; import rules D1 (a) and (c) hold; per original file, the multiset of string literals, `sql`/`sqlu` interpolations, `Future`/`ec` tokens and
   `implicit` declarations is equal. Mutations it must catch: a changed character in a string literal, a dropped
   member, a reordered `val`, and an injected `ExecutionContext.Implicits.global` import.
2. **Bytecode comparison** (D2).
3. **Tests**: `sbt testFull` in exact-partition shards, each well under the 600 s tool timeout, before (at the base) and
   after, on the lane-private DB; the sorted (suite, test, outcome) lists are byte-identical and totals equal. Then the
   specs that read `src/main` source text (found by `git grep` for each original file name/path) re-run at the final
   head.
4. **Gates**: `check:scala-quality`, the schema-drift check (`check:schemas`), `check:openspec`, any guard script
   whose target list names a split file (re-pointed, its selftest green, and shown still to cover the moved code by
   one mutation), and the pre-commit hook.
5. **e2e smoke**: about 10 specs over pipeline create/run, proposal apply, the workspace assistant context, authoring
   and an insight panel, on the lane DB, 2 Playwright workers; insight/ask specs judged only on a keyless backend
   (`scripts/e2e-backend.sh lane-start` with `ANTHROPIC_API_KEY` empty).

### D6. Pointers

A whole-repo `git grep -w` for each original file name and each moved member's `File.scala` reference in comments,
READMEs (`services/pipelines/README.md`), `docs/` and guard scripts; pointers in production code, READMEs and docs are
updated; pointers in archived openspec changes are history and left alone; pointers in test files are updated only
when the test file is otherwise touched (and is then at or under 400 lines), else recorded. Pointers in other
sub-waves' files or HEL-1961's files are recorded, never edited (C3). Known guard: `ExistenceNotLeakedRows.scala`
counts `Forbidden(` construction sites per file name (`PipelineRunExecutor.scala` 2, `PipelineService.scala` 1,
`InsightRenderService.scala` 1); the grouping keeps those sites in their files, and if any grouping moves one, the
guard is re-pointed (D5.4).

## Risks / Trade-offs

- [A moved `val` becomes forward-referenced or a trait adds an initialiser] → D2 rule plus `<init>` putfield-order
  comparison.
- [An implicit resolves differently after a move (EC, JSON format, ordering)] → external-reference multiset comparison
  per original class; any residual is explained or the move is reverted.
- [Visibility widening exposes a member wider than intended] → widen only to the enclosing package, only when
  cross-file referenced, each listed.
- [Conflict with 5a/5b/HEL-1961 merging first] → those diffs are disjoint from these nine files (checked at Setup);
  merge main before the final gate and re-run the proof affected by the merge.
- [A guard that scans a file by path silently stops covering moved code] → D5.4 re-point plus a mutation.

## Migration Plan

None (no runtime change). Rollback is a revert of the squash commit.

## Open Questions

None.

## Gate-Chain Implications Checklist

Not applicable unless the change edits `.husky/**` or a script the pre-commit hook runs. If a guard script the hook
runs must be re-pointed (D5.4), answer here before Delivery:
- What does it execute?
- What environment does it inherit, and from where?
- Does it write anything outside its own sandbox?
- Does it behave differently from a linked worktree than from a main checkout?
- What happens on its first run?
