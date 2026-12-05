## Context

Three files in `com.helio.services.sources` are over the ~400-line limit at 1c0faea99 (post-HEL-1961):

- `DataSourceService.scala` 1531: `final class DataSourceService(dataSourceRepo, fileSystem, resolveHost, isBlocked,
  auditService = null, autoRunTriggerService = null, connectorRepo = null)(implicit ec: ExecutionContext,
  @annotation.unused mat: Materializer, system: ActorSystem[_])` (lines 57-1403), its companion `object
  DataSourceService` (1404-1486: `SubmitKeyConflictMessage`, `validateStatic`, `StaticChecked`, `DatasetMaxRows`, ...)
  and top-level `RowWriteRow`/`RowWriteResult`/`RowListResult`/`RowMutationResult` case classes and companions
  (1488-1531). Class vals: `log` (`getLogger(getClass)`), `staticMaxRows`, `connectorCleanup`.
- `SourceService.scala` 505: `final class SourceService(dataSourceRepo, connector, auditService = null, connectorRepo =
  null, val sqlResolveHost, val sqlIsBlocked)(implicit ec: ExecutionContext)` and companion `object SourceService`
  (`RestCreatePlan`, `InlineDryRunSchema`). Class vals: `log` (`getLogger(classOf[SourceService])`), `lazy val
  configEdit`.
- `ContentSourceSupport.scala` 438: top-level `sealed trait EgressCheck` + `object EgressCheck` (lines 17-27), and
  `object ContentSourceSupport` (vals `log`, `fetchSizeLimitBytes`, `textMaxBytes`/`pdfMaxBytes`/`imageMaxBytes` read
  from `sys.env` at object init, `hostCharsetPattern`, `TextExtensions`/`PdfExtensions`/`ImageExtensions`; defs for
  metadata fields, SSRF egress checks, pinned transport, `fetchUrl`/`fetchUrlWithLimit`, extension/filename helpers).
  Referenced as `ContentSourceSupport.<member>` from ~260 sites in `backend/src`.

Scala is 2.13 (no `export`). Both service classes are `final`, so nothing subclasses or overrides them, but tests
construct them positionally and with named/default arguments.

Path-bound tests/guards known at planning (D4a): `RestSourceConstructionSiteSpec` asserts the one create-time
`RestSource(...)` construction site is in `backend/src/main/scala/com/helio/services/sources/SourceService.scala`
(`createRestWithConfig`).

## Goals / Non-Goals

Goals: the three files and every new file at or under ~400 lines (aim at or under ~360 for headroom); byte-identical
member bodies; zero call-site change; a mechanical proof of all of that, reusing the 5a/5b method
(`openspec/changes/archive/2026-12-04-split-persistence-repository-files`, `...-split-api-protocol-model-files`).

Non-goals: any behaviour, message, Future/ExecutionContext, logging, initialization, API or test change; renaming
members; fixing anything found (follow-up triage escalation instead); files outside `services/sources` except the doc
pointer in D6.

## Decisions

### D1. Split class/object bodies into package-private self-typed traits mixed in (not delegation, not new objects)

Each class/object keeps its name, constructor, file and companion. Cohesive groups of members move verbatim into new
traits in the same package and directory, named `<Owner><Group>Ops` (repo precedent: `PanelPatchOps`,
`DashboardContentsOps`, 5a's `*Ops`), e.g. `private[sources] trait DataSourceRowOps { self: DataSourceService => ... }`
and `private[sources] trait ContentSourceEgressOps { self: ContentSourceSupport.type => ... }`. The class becomes
`final class DataSourceService(...)(implicit ...) extends DataSourceContentIngestOps with DataSourceRowOps ...`; the
object becomes `object ContentSourceSupport extends ContentSourceEgressOps with ...`.

Why: a mixin keeps every member on the same type with the same signature (`ContentSourceSupport.checkEgress`,
`dataSourceService.appendRows`), so no call site, import or test changes, and internal calls keep the same receiver.
A new object would need forwarders or ~260 call-site edits.

Rules:
- Moved members are copied byte-for-byte from `git show <base>:<path>` by line range (generator script, never
  retyped), with their leading scaladoc/comment block. Trait bodies keep the two-space member indentation.
- Traits contain only `def`s; no nested type moves (none exists in the three bodies, and moving one would change its
  binary name). Every `val`/`lazy val`/`var` and every
  construction/initialization-time effect stays in the class/object body in its original relative order, so
  initialization evaluates exactly what it did before (Scala 2 initializes trait bodies before the class/object body;
  a moved val reading a class val would see `null`/0). Specifically `log` in all three, `staticMaxRows`,
  `connectorCleanup`, `configEdit`, `fetchSizeLimitBytes`, the three `sys.env` size vals, `hostCharsetPattern` and the
  three `*Extensions` sets stay where they are. Logger identity is therefore unchanged (`getClass` is still evaluated
  in the same class/object body).
- No `final`, `override`, default-argument or `implicit` changes. Default arguments stay on the same method.
- Imports: a new file's file-level imports are a subset of the original file's file-level imports (base lines
  verbatim, or with unused non-implicit selectors removed); wildcard and implicit-bearing imports (`spray.json._`,
  `SourceConfigParsing._`, `scala.concurrent.duration._`, ...) are never removed from a file whose moved text could
  use them. Pruning rule (this build sets no `scalacOptions`/`-Wunused` and `check-scala-quality.mjs` has no
  unused-import check, so the rule is textual and mechanical): a named, non-implicit import selector is pruned from a
  file only when its simple name has zero occurrences in that file's non-import text (whole-word match); wildcard
  selectors (`_`) and implicit-bearing names (any named import whose target is an implicit def/val/object) are
  never pruned. Every pruned selector is recorded in `evidence/modifier-changes.txt` (file, selector). A new file starts from the original's import lines and
  applies that rule; the original applies the same rule after the move. Any pruning is covered by the D5.3 bytecode
  reference comparison (a pruned import that changed resolution changes the refs). Traits declare no `implicit`
  definitions.
- Pure helpers with no state may move to a trait; they do not move to a separate object.

### D2. Visibility widening and constructor parameters (symmetric rule)

A self-type does not grant access to `private` members, and a trait's `private` members are not visible to the class.
Rule: a `private` member (moved or not) is widened to `private[sources]` (never public or `protected`) iff it is
referenced from a file other than the one it ends up in; otherwise it keeps `private`. Constructor parameters a trait
uses become `private[sources] val` in place (e.g. `dataSourceRepo`, `fileSystem`, `resolveHost`, `isBlocked`,
`auditService`, `autoRunTriggerService`, `connectorRepo`; `SourceService`'s `dataSourceRepo`, `connector`,
`auditService`, `connectorRepo`), and the implicit parameters a trait needs become implicit vals in place:
`(implicit private[sources] val ec: ExecutionContext, @annotation.unused mat: Materializer, private[sources] val
system: ActorSystem[_])` (only the ones a trait actually uses; `mat` stays as is unless a trait uses it). This keeps
exactly one implicit of each type in scope for trait bodies via the self-type, so every Future/`map`/`flatMap` resolves
the same `ec` and every `fetchUrl` the same `system`. Already-public `val sqlResolveHost`/`sqlIsBlocked` are unchanged.
Positional and named constructor calls are unchanged. Every widening is listed in `evidence/modifier-changes.txt`
(member, file, referencing file(s)).

`private[sources]` members compile to public JVM methods; D5.3 lists them as expected additions.

### D3. Companions stay; top-level types may move to their own file

Companion objects (`object DataSourceService`, `object SourceService`) stay in the same file as their class (required
by Scala) and keep their members. Top-level types whose FQN is package-level may move verbatim to a sibling file in the
same package with no FQN change: `EgressCheck` (trait + object) to `EgressCheck.scala`, and the
`RowWriteRow`/`RowWriteResult`/`RowListResult`/`RowMutationResult` group to e.g. `DataSourceRowResults.scala`. No
importer changes.

### D4. Grouping and budgets

Target: every original and new file at or under ~400 lines (aim ~360). Group by behaviour, keeping a method next to
the private helpers only it uses. Indicative grouping (executor confirms counts and may adjust, recording why):
- `DataSourceService`: content ingestion creates (CSV/CSV-URL/text/PDF/image create + `ingest*` + `pdfFields` +
  `csvUrlErrorToServiceError`), refresh paths (`refresh`, `applyStaticRefresh`, `refresh*`/`finish*Refresh`,
  `inferAndStoreRefreshedSchema`, `upsertSourceDataType`), dataset rows and schema (`appendRows` ... `updateDatasetSchema`,
  `parseCursor`/`parseLimit`/`parseInstant`), delete (`delete` ... `referenceConflict`), preview/infer; the class keeps
  constructor, vals, shared helpers (`audit`, `compensatingFileCreate`, `deleteCreatedRow`, `deleteStoredObject`,
  `triggerAutoRun*`, `*MaxBytes`) and the small CRUD (`findAll`/`findById`/`createStatic`/`update`) unless budget
  requires otherwise.
- `SourceService`: create paths stay in `SourceService.scala` (D4a pin: `createRestWithConfig` with its
  `RestSource(...)` line stays); infer/test and refresh/preview groups move.
- `ContentSourceSupport`: `EgressCheck` moves (D3) and one cohesive def group (e.g. pinned transport + `fetchUrl` /
  `fetchUrlWithLimit`, or the egress checks) moves to a trait.
Every member's destination is recorded in `evidence/split-method.txt` (member -> file, base line range); the
generator script is committed as `evidence/split-generators.txt`.

### D4a. Path-bound guards and tests pin members in place

Before grouping, `git grep` each file path and name across `scripts/`, `backend/src/test`, `.github/`, `frontend/`,
`e2e/`, `docs/`; commit the hit list. Any path-bound guard/test fixes the members it reads to their original file.
Known: `RestSourceConstructionSiteSpec` pins the `RestSource(...)` construction in `createRestWithConfig` to
`SourceService.scala`. Any guard that scans file paths for SSRF/egress usage (check `scripts/` for files naming
`ContentSourceSupport`) is honoured the same way; if a guard has a target-file list, a new file split from a target is
added to it (the only permitted guard edit, listed in `modifier-changes.txt`).

### D5. Proof (replaces red-first; pure refactor)

All records committed as `.txt` under the change's `evidence/`.
1. **Member-verbatim check.** A script parses each base file and the after set (original + new files) into members
   (leading scaladoc/comments through the matching end), keyed by name+signature, and compares bodies. Every base
   member appears exactly once after; bodies byte-identical except D2 modifier edits, each listed. Non-member lines of
   new files are limited to the package line, imports (subset rule D1), trait header (with self-type) and braces; no
   `implicit` keyword in a new trait file except within moved, byte-identical members (e.g. `fetchUrl`'s local implicit
   vals and `(implicit system: ActorSystem[_])` parameter lists stay as they were).
2. **Text invariants.** Multisets over the three base files vs the after set of every string literal and
   interpolation (full text, so error/refusal messages are byte-identical), and per member the counts of `Future(`,
   `Future.successful`, `.recover`, `implicit`, `getLogger`, `log.`, `sys.env`. Must be equal; the checker prints base
   totals so a zero-count token is visible.
3. **Bytecode.** (a) Signatures: `javap -p` of `DataSourceService`, `SourceService`,
   `ContentSourceSupport`/`ContentSourceSupport$`, `EgressCheck*`, `RowWrite*`/`RowList*`/`RowMutation*` base vs after:
   same public members with same signatures; additions limited to D2 widenings, trait interfaces and the mixin
   forwarders Scala emits. (b) References, compared PER GROUP (granularity stated explicitly): a group is one original
   class or object together with its companion and every trait split from it (all their class files, synthetic lambda
   methods included, since a moved lambda lands in the trait's class file). Over each group, base vs after, compare
   the multiset of every `javap -c -p` reference (invoked method, field ref, string/numeric constant), with owners in
   the group normalised to `SELF`, and SELF member refs KEPT under a normalisation that maps base `getfield SELF.x` and
   after `invokevirtual/invokeinterface SELF.x()` (the accessor a `private[sources] val` or self-type access compiles
   to) to the same key `SELF.x`, ignores the invoke opcode for SELF method refs too (a widening can turn
   `invokespecial` into `invokevirtual`/`invokeinterface` for the same `SELF.name`), and drops only trait-forwarder/`$init$` plumbing. So which self members (`ec`,
   `system`, `log`, constructor fields) each group reads, and which external methods/constants it uses, must be equal.
   This proves no implicit, overload or ExecutionContext resolution changed at group level; per-member attribution of
   ExecutionContext/logger use is additionally covered by D1/D2, D5.1's no-new-`implicit` rule and D5.2's per-member
   token counts. (c) Logger count: exactly one `LoggerFactory.getLogger` call per original class/object, none in a
   trait. Existing test `DataSourceDeleteAutoConnectorSpec` (attaches an appender to
   `getLogger(classOf[DataSourceService])`) additionally pins that logger's name in D5.5.
4. **Red for the checkers.** Before any split commit, run checks 1-3 against a mutated copy in a detached
   `git worktree add --detach` under the main checkout's `.concertino/scratch/HEL-1985/` (one message literal changed
   by one character; a val moved into a trait; an extra `implicit val ec` added in a trait; a pruned implicit import;
   and a moved method's `Future(...)`/`map` made to run on a different ExecutionContext, e.g. passing
   `system.executionContext` explicitly), show each goes red in the check that claims to catch it (the
   ExecutionContext mutation must go red in D5.3(b)), commit the red output, then `git worktree remove` it.
5. **Tests.** `sbt testFull` in exact-partition shards (each comfortably under the 600 s tool timeout), before and
   after, with the lane-private DB: identical sorted full-name multisets, (name, outcome) multisets and totals. Test
   sources unchanged (`git diff --stat <base> -- backend/src/test` empty).
6. **Gates.** `check:scala-quality` (over-250-line warnings are informational), schema-drift check,
   `RestSourceConstructionSiteSpec`, `check:openspec`, the pre-commit hook, and an e2e smoke of sources flows:
   `e2e/hel1079-dataset-management-ui-live.spec.ts`, `e2e/hel1080-dataset-row-grid-live.spec.ts`,
   `e2e/hel1907-edit-source-settings.spec.ts`, `e2e/hel1628-source-sample-label.spec.ts` (Playwright 2 workers, lane DB,
   servers via start-servers.sh; full spec files).

### D6. Pointers

`git grep -w` each moved member name and original file name in READMEs, `docs/`, openspec specs and production
comments; update pointers that would now name the wrong file (known: `docs/live-draft-preview.md` cites
`DataSourceService.scala:74,1427`, `SourceService.scala:423,461`, `DataSourceService.scala:1349-1358`; update them to the
new file/member names, preferring member names over line numbers). Test files and frontend comments
(`datasetRowsThunks.ts`) are not edited; their pointers are recorded in the hit list as left untouched (they name the
class/file, still correct if members stay on the class type).

### D7. Merge from main before the final gate

Merge origin/main into the branch before the final-gate skeptic (keep both sides' rows if `test-suite-weights.tsv`
conflicts). If main changed any of the three base files since 1c0faea99, re-split from main's version (re-run the
generator against the new base) rather than hand-merging. Re-run D5.1-D5.3 and the backend compile after the merge.
Then measure all tracked `backend/src/main/**/*.scala` line counts at the final head and record whether any is over
400 (this decides whether the PR may close HEL-1949, per ticket.md).

## Risks / Trade-offs

- [Init-order null in an object or class] -> D1 keeps every val in the class/object body; D5.4 mutation proves the
  checker catches a moved val.
- [Implicit ambiguity / different ExecutionContext] -> D2 single implicit val reached via self-type; D5.3 bytecode refs.
- [Logger name change] -> `log` stays in each original body; D5.3 counts getLogger calls.
- [Message text drift] -> D5.2 literal multiset.
- [Parallel lanes] -> files disjoint from 5c and HEL-1963; D7 re-split if main moved.
