## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (planning artifacts uncommitted in the worktree).

### What I verified (with evidence)

- **Line counts**: `wc -l` on the six files gives 1545 / 1418 / 912 / 821 / 453 / 407, 5556 total. Matches ticket and proposal.
- **Scala version**: `build.sbt:4` `ThisBuild / scalaVersion := "2.13.15"`, so there are no `export` clauses. D3's reasoning holds.
- **Test subclasses that override repository methods exist and are many.** Examples: `LateFinisherSpecBase.scala:74/95/131`, `Hel1503EditorRunGapsSpec.scala:189/196/353`, `OutputPatchGrantRecheckSpec.scala:111`, about 20 `new DataSourceRepository(null)(ec) { ... }` sites (InProcessPipelineEngine*Spec, JoinColumnCollisionSpec, LookupColumnCollisionSpec, SourceSampleServiceSpec, ParityRunner, SparkJobSubmitterSpec, RunBackendFixture). Mixins rather than delegation (D1) is the right call: virtual dispatch on `this` stays the same.
- **Init order / null ctx**: the class-body vals in `DataSourceRepository` (lines 36-44: `log`, `table`, `referenceRepo = new DataSourceReferenceRepository(ctx)`, `warnedRowIds`) construct today with `ctx = null`. Keeping every val in the class (D1) keeps that. The class bodies define no implicit vals, so no implicit is stranded. `PipelineStepRepository`'s `lazy val rootRepoForCycleCheck` and mid-file `private val MaxDeleteAttempts` (line 1052) are vals that D1 keeps in the class.
- **Self-type access**: a self-type does not expose `private` class members, so widening is required (D2 is correct). An implicit member reached through the self-type is in implicit scope in the trait body. The repo already relies on this: `DashboardContentsOps.scala:74` calls `DBIO.map` using `DashboardRepository`'s `implicit protected val ec` via `self: DashboardRepository =>`. `(implicit private[pipelines] val ec: ExecutionContext)` is valid ClassParam syntax.
- **Choosing `private[pkg]` over the precedent's `protected val`** (`PanelRepository.scala:20-22`) is the safer choice. Of all the subclass sites, only `DataSourceReferenceGuardDeleteSpec.scala:258` is in a widened package (`persistence.sources`). It passes its outer `ctx`/`ec` to the constructor, so if an identifier rebinds to the inherited member, it gets the same object.
- **Helpers named in D1** (`trunkOf` 1194, `tailsOf` 1364, `executionOrder` 1398) are class members, not companion members. The claim is accurate.
- **Pool/context API actually used**: `grep -o 'ctx\.[a-zA-Z]+'` over the six files finds only `ctx.withSystemContext` (88) and `ctx.withUserContext` (58). `DbContext.scala:34,50,63,70` defines exactly `withUserContext`, `withSystemContext` and `withSystemPinnedSession`, and `db`/`privilegedDb` are plain constructor parameters, not members.
- **Class-body imports exist and matter**: every class has `import XRepository._` in its body (e.g. `DataSourceRepository.scala:34`). That import brings the companion implicits `instantColumnType`, `jsonbStringType: BaseColumnType[String]` and `schemaFieldsColumnType` (lines 1308-1327) into scope. `NodeSnapshotRepository.scala:89` also imports `NodeSnapshotFilterSql.{filterWhereFragment, orderByFragment}` in the class body. `PipelineStepRepository.scala:13` and `PipelineRunRepository.scala:7` import `PipelineRepository.instantColumnType` at file level.

### Verdict: REFUTE

The approach (self-typed mixins, vals stay in the class, package-private widening, companions stay put) is sound. Three defects in the artifacts would mislead the executor or leave a hole in the proof. Each is cheap to fix.

### Change Requests

1. **D5.2's token list contradicts ground truth (design.md, Context bullet 2 and D5.2).** The design says it "verified by grep" that repositories use "raw `ctx.db.run`, snapshot variants" and `withSystemSnapshot`. None of these appear in the six files: there are 0 `ctx.db` hits, `DbContext.db` is not even an accessible member, and no snapshot-context method exists. `withSystemPinnedSession`, which is part of the real `DbContext` API, is not listed. A checker counting non-existent tokens is vacuous for them, and misses a swap to the real third method.
   - Revise the Context facts and the D5.2 list so they are derived from `DbContext`'s actual public `def`s (`withUserContext`, `withSystemContext`, `withSystemPinnedSession`) plus `.transactionally`, `pg_advisory`, `forUpdate`, `sql"`, `sqlu"`.
   - Require the checker to print the base count of every token, so a zero-count token is visible rather than silently "equal".
2. **The proof does not check non-member text, which is where a silent pool or implicit swap would actually come from (D5.1-D5.3).**
   - D5.1 compares member bodies only, and D5.2 and D5.3 are textual or signature-level. A new trait file's imports and its trait-body import line are unchecked. An executor fixing a compile error by adding `import scala.concurrent.ExecutionContext.Implicits.global`, a different `instantColumnType`/`jsonbStringType` import, or a trait-local implicit would move `Future`/`DBIO` callbacks onto a different pool or change a column mapper. Every member would stay byte-identical, every test would stay green, and no D5 check would see it.
   - Add a rule to D1/D2 and to tasks C2/C3:
     - (a) A new trait file's file-level imports must be a verbatim subset of the original file's file-level imports.
     - (b) The class-body import line(s) (`import XRepository._`; for NodeSnapshot also `import NodeSnapshotFilterSql.{filterWhereFragment, orderByFragment}`) are reproduced verbatim as the first statement inside each trait body, following the repo precedent `PanelPatchOps.scala:15`, not hoisted to file level.
     - (c) Traits declare no `implicit` definitions.
   - Extend the D5.1 checker to enforce (a)-(c) on every new file's non-member lines.
   - Extend D5.4's red run with a third mutation: an added `import scala.concurrent.ExecutionContext.Implicits.global` in a trait file must go red.
3. **D2 covers only one direction of widening, which leaves C3 ("only permitted body edits are D2") contradictory.**
   - D2 permits widening a class `private` member that a trait references. A `private def` moved *into* a trait that is still called from the class body, a sibling trait or the companion object must be widened too. Example: `PipelineStepRepository.rowToDomain`/`encodeConfig`/`siblingsQuery`, wherever they end up relative to their callers. D2 does not permit that edit, so an executor either breaks C3 or splits groups to dodge it.
   - State the rule symmetrically: a `private` member, whether moved or not, is widened to `private[pipelines]`/`private[sources]` only when it is referenced from a different file than the one it ends up in, and otherwise it keeps `private`.
   - Make the `evidence/modifier-changes.txt` entry name the referencing file, so each widening is justified mechanically.

### Non-blocking notes

- D5.1 should state that a member's leading scaladoc/comments move with it and are part of the byte-identical span. Otherwise a dropped or duplicated doc comment is not caught. This is not behaviour, but the D6 pointers live there.
- Naming: the precedent traits are `*Ops` (`PanelPatchOps`, `DashboardContentsOps`), while the design uses `<Repository><Group>`. Either is fine, but pick one deliberately.
- Widening a `private` def makes it virtual. No test subclass declares a same-named member without `override` (that would fail loudly at compile time anyway), so this is not a risk. It is noted only because the javap additions in D5.3 will include these.
- D5.4's red run proves only that the textual checker detects textual edits. Once change request 2 lands it also covers the import vector, which is the realistic non-textual one.
