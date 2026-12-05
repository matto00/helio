## Context

Six repository files in `com.helio.infrastructure.persistence.{pipelines,sources}` are over the ~400-line limit
(re-measured at af2a9bbea): `PipelineStepRepository` 1545, `DataSourceRepository` 1418, `PipelineRunRepository` 912,
`PipelineRepository` 821, `OutputRepository` 453, `NodeSnapshotRepository` 407. Scala is 2.13.15 (no `export`
clauses). Each file is one `class XRepository(ctx: DbContext, ...)(implicit ec: ExecutionContext)` plus a companion
`object XRepository` holding `*Row`/`*Table` Slick types and small ADTs (NodeSnapshotRepository has the object first).

Facts that constrain the split (verified by grep at the base):

- Tests subclass these repositories and override methods: `new DataSourceRepository(appCtx) { ... }`,
  `new DataSourceRepository(null)(ec) { ... }` (InProcessPipelineEngineConnectorsSpec, so construction must not
  dereference `ctx`), `extends PipelineRunRepository(c)`, `extends OutputRepository(c)`,
  `extends NodeSnapshotRepository(c)`, `extends PipelineStepRepository(ctx)`, `extends PipelineRepository(ctx, dsRepo)`
  (LateFinisherSpecBase, Hel1503EditorRunGapsSpec, OutputPatchGrantRecheckSpec, PatchSetUndo*Spec, and others). An
  override in a subclass must still intercept every internal call it intercepts today.
- Repositories pick their pool/session per method through `DbContext`'s public API, which is exactly
  `withUserContext` (app pool, RLS applies in prod), `withSystemContext` (privileged, RLS-bypassing) and
  `withSystemPinnedSession` (`DbContext.scala`); the six files use only the first two today (58 and 88 sites), plus
  `.transactionally`, advisory locks and `forUpdate`. `DbContext.db`/`privilegedDb` are constructor parameters, not
  members. RLS never runs in dev/CI (MISTAKES.md), so a pool swap would pass every test and break prod.
- Five class bodies start with `import XRepository._`, which brings companion implicits (`instantColumnType`,
  `jsonbStringType: BaseColumnType[String]`, `schemaFieldsColumnType`, ...) into scope; NodeSnapshotRepository's
  class body has no `import NodeSnapshotRepository._` and imports only
  `NodeSnapshotFilterSql.{filterWhereFragment, orderByFragment}`. The class-body import lines are read per file from
  the base, never assumed. PipelineStepRepository and
  PipelineRunRepository import `PipelineRepository.instantColumnType` at file level.

## Goals / Non-Goals

Goals: every one of the six files, and every new file, at or under ~400 lines; byte-identical member bodies; zero
call-site change; a mechanical proof of all of that.

Non-goals: any behaviour, SQL, query-shape, transaction, pool, migration, API or test change; renaming members; fixing
anything found (follow-up triage escalation instead); files of other sub-waves or HEL-1961's files.

## Decisions

### D1. Split each class body into package-private traits mixed into the class (not delegation)

Each repository class keeps its name, constructor and file. Cohesive groups of members move verbatim into new traits
in the same package and file directory, e.g. `PipelineStepReorderOps.scala` holding
`private[pipelines] trait PipelineStepReorderOps { self: PipelineStepRepository => ... }` (naming follows the repo
precedent `PanelPatchOps`/`DashboardContentsOps`: `<Entity><Group>Ops`; group = a behaviour cluster such as Reorder,
Delete, Topology, Insert, Rows, Schema, WriteBack, Assertions, Retention, Summaries). The class becomes
`class XRepository(...)(implicit ...) extends XRepositoryA with XRepositoryB ...`.

Why traits, not collaborator classes with forwarders: with delegation, an internal call from a moved method to another
member would go to the collaborator and bypass a test subclass's override, silently changing what the overriding
tests exercise. A mixin keeps `this` the same object, so virtual dispatch is unchanged. Mixed-in methods also stay
members of the class type (same signature, same call sites, same overridability).

Rules:
- Moved members are copied byte-for-byte (same indentation; trait bodies indent two spaces like the class body).
  The only permitted edits are those in D2, each enumerated in `evidence/modifier-changes.txt` with the reason.
- Traits contain only `def`s (and nested types if needed). Every `val`/`lazy val`/`var` and every constructor-time
  side effect stays in the class body in its original order, so construction evaluates exactly what it did before
  (Scala 2 initializes trait bodies before the class body; a moved `val` that reads a class val would see `null`,
  and `new DataSourceRepository(null)(ec)` must still construct). A trait needing a class val/table declares nothing
  and reaches it through the self-type (D2).
- No `final`, `override` or default-argument changes. Default arguments stay on the same method.
- A member's leading scaladoc/comment block moves with it and is part of its byte-identical span.
- Imports and implicits (closes the non-member hole; the repo precedent is `PanelPatchOps.scala`):
  (a) a new trait file's file-level imports are a subset of the original file's file-level imports: each line is
  a base line verbatim or a base line with unused non-implicit selectors removed (plus nothing else). Unused
  non-implicit imports/selectors are pruned from originals and traits (no dead imports); implicit-bearing names
  (`setTextArray`, `schemaFieldJsonFormat`, `instantColumnType`, ...) and wildcard imports are never removed.
  Every pruning is proven to change no resolved implicit or overload by a before/after `javap -c -p`
  external-reference comparison (amended by the orchestrator after evaluation cycle 1);
  (b) a trait body's first statement(s) are exactly the class-body import line(s) of the base class it is split
  from, verbatim (for the five `import XRepository._` classes that line; for NodeSnapshotRepository only
  `import NodeSnapshotFilterSql.{filterWhereFragment, orderByFragment}`), never hoisted to file level and never
  adding a line its base class body did not have;
  (c) traits declare no `implicit` definitions of any kind (the only implicit `ExecutionContext` in scope is the
  class's own, reached via the self-type, D2).
- Pure helpers with no repository state (e.g. `trunkOf`, `executionOrder`, `tailsOf`) may move to a trait as well;
  they do not move to a separate object (that would need forwarders and change dispatch).

### D2. Visibility widening only for cross-file references (symmetric rule)

A self-type does not grant access to `private` members of the class, and a trait's `private` members are not visible
to the class, sibling traits or the companion. Rule: a `private` member, whether moved or not, is widened to
`private[pipelines]` / `private[sources]` (package-private; never public or `protected`) if and only if it is
referenced from a different file than the one it ends up in; otherwise it keeps `private`. This covers class members a
trait reads (table queries, `log`, lock helpers, constructor parameters) and trait members the class, a sibling trait
or the companion calls (e.g. `rowToDomain`, `encodeConfig`, `siblingsQuery`, wherever they land). Each entry in
`evidence/modifier-changes.txt` names the member, its file, and the referencing file(s). The implicit `ExecutionContext` constructor parameter, and `ctx` /
`locks` / other constructor parameters a trait uses, become `private[pipelines] val` / `private[sources] val` (for
`ec`: `(implicit private[pipelines] val ec: ExecutionContext)`), keeping the implicit in scope for trait bodies via
the self-type without a second implicit of the same type (no ambiguity). Subclasses in tests pass constructor
arguments positionally, so this changes no call site. Every widening is listed in `evidence/modifier-changes.txt`.

Bytecode note: `private[pkg]` members compile to public JVM methods; the javap comparison (D5) lists them as expected
additions.

### D3. Companion objects stay put

`*Row`, `*Table`, ADTs and helpers in each companion object keep their place and fully qualified names (e.g.
`PipelineStepRepository.PipelineStepRow`, `DataSourceRepository.DataSourceTable`). Scala 2.13 has no `export`, and
type-alias re-exports change pattern-matching/companion semantics subtly. If a file cannot reach ~400 lines without
moving part of its companion, the moved part goes to a new top-level object and EVERY importer is updated in this PR
(test files touched only for imports stay at or under 400 lines); the executor names this in the split record.
`NodeSnapshotRepository` (407) is expected to reach the limit by moving one class-member group (D1).

### D4. Grouping and budgets

Target: originals and new traits each at or under ~400 lines (aim at or under ~350 for headroom). Group by behaviour,
keeping a method next to the private helpers only it uses. Every original file's resulting members are recorded in
`evidence/split-method.txt` (member -> file, with the base line range). The split may be generated by a script that
copies line ranges from `git show <base>:<path>`; if so the script's method is described there and the files are
named as generated.

### D4a. Path-bound guards and tests pin members in place

Before grouping, `git grep` each of the six file paths and file names across `scripts/`, `backend/src/test`,
`.github/` and `frontend/`; commit the hit list with the D6 list. Any path-bound guard or test fixes the members it
reads to their original file. Known at planning:
- `scripts/check-node-root-encoding.mjs` (+ selftest): `TARGET_FILES` includes `OutputRepository.scala` and
  `NodeSnapshotRepository.scala`, with exemptions keyed by file for `overwriteRowsActionRendering`, `listRows` and
  `nodeFilterFragment` and a selftest that reads the real files ("3 raw hits") and keys on the literal
  `"  private def nodeFilterFragment"`. Rule: those three exempted members stay in `NodeSnapshotRepository.scala`
  AND keep their declaration text, modifier included (`nodeFilterFragment` stays `private def`, so every caller of it
  stays in that file too; `overwriteRowsActionRendering` keeps `private[persistence]`). For NodeSnapshotRepository
  the group that moves is the overwrite group `overwriteRows`/`overwriteRowsWith`/`batchesOf`/`overwriteRowsAction`
  (plus their scaladoc) into a trait, leaving the class about 350 lines (executor confirms the count). The same
  declaration-text pin would apply to `BinaryRefRepository`'s `"  private def selectQuery"`, which is out of scope; every new trait file split from `OutputRepository` or
  `NodeSnapshotRepository` (or any other `TARGET_FILES` member) is added to `TARGET_FILES` in the same PR (the only
  permitted guard edit; listed in `evidence/modifier-changes.txt`), so no moved `node_step_id`/`nodeStepId` predicate
  leaves the guard's scan. `npm run check:node-root-encoding` and `npm run check:node-root-encoding:selftest` are D5.6
  gates.
- `RestSourceConstructionSiteSpec` pins `DataSourceRepository.rowToDomain`'s `RestSource(...)` construction to
  `.../sources/DataSourceRepository.scala`: `rowToDomain` stays in `DataSourceRepository.scala`.

### D5. Proof (replaces red-first; pure refactor)

All records are committed as `.txt` under the change's `evidence/`.
1. **Member-verbatim check.** A script parses each base file and the after-tree (original + new trait files) into
   members (leading scaladoc/comments through the matching end), keyed by name+signature, and compares bodies.
   Every base member must appear exactly once after; bodies byte-identical except the D2 modifier edits, each listed.
   It also checks every new file's non-member lines: file-level imports a verbatim subset of the original's (D1a),
   the trait body's first statement(s) equal to the class-body import line(s) the checker reads from that base
   class body (D1b), no `implicit`
   keyword in any new trait file (D1c), and nothing else outside members except the package line, the trait
   header and braces.
2. **SQL / query / pool invariants.** Multisets over the six base files vs the after set: every `sql"`/`sqlu"`
   interpolation literal (full text), and per member the counts of each of `DbContext`'s public defs
   (`withUserContext`, `withSystemContext`, `withSystemPinnedSession`) plus `.transactionally`, `pg_advisory`,
   `forUpdate`, `sql"`, `sqlu"`. Must be equal. The checker prints the base total of every token so a zero-count
   token is visible, not silently "equal".
3. **Signature check.** `javap -p` (or `-public -protected` plus package-private listing) of each of the six classes
   and companion classes, base vs after: same public members with same signatures; additions limited to the D2
   widenings (and trait interfaces).
4. **Red for the checkers (C12 analogue).** Before any split commit, run checks 1 and 2 against a deliberately mutated
   scratch copy (one SQL character changed; one `withUserContext` changed to `withSystemContext`; an added
   `import scala.concurrent.ExecutionContext.Implicits.global` in a trait file) produced in a
   detached `git worktree add --detach` under the main checkout's `.concertino/scratch/HEL-1982/`, show both go red,
   commit the red output, then remove that worktree.
5. **Tests.** `sbt testFull` in exact-partition shards (each comfortably under the 600 s tool timeout), before and
   after, with lane-private DB: identical sorted full-name multisets and (name, outcome) multisets and totals. Test
   sources unchanged (`git diff --stat <base> -- backend/src/test` empty unless D3 import edits).
6. **Gates.** `check:scala-quality` (over-250-line warnings are informational), `check:node-root-encoding` and its
   selftest, schema-drift check, `check:openspec`, the pre-commit hook, and an e2e smoke (a
   small set of existing pipeline + data-source specs, Playwright 2 workers, lane DB, servers via start-servers.sh).

### D6. Pointers

`git grep -w` for each moved member name and original file name in `README.md`s (package READMEs list files),
docs, openspec specs and comments; update pointers that name the wrong file in production sources, READMEs, docs and
openspec specs. Test files (backend `src/test`, frontend `*.test.ts(x)`, e2e) are NOT edited, comments included, so
D5.5's empty test diff holds: their stale pointers (e.g. `WorkspaceContextServiceSpec.scala:127`,
`draftOps.test.ts:64/205/263`) are recorded in the hit list as left untouched. Hit list committed.
`backend/project/test-suite-weights.tsv` is not expected to change (no test class changes).

### D7. Merge from main before the final gate

Merge origin/main into the branch before the final-gate skeptic (keeping both sides' rows if
`test-suite-weights.tsv` conflicts), and re-run checks 1-3 and the backend compile after the merge.

## Risks / Trade-offs

- [Init-order null] -> D1 keeps all vals in the class; `new DataSourceRepository(null)(ec)` tests cover construction.
- [Override bypass] -> D1 mixins, not delegation.
- [Pool/context swap invisible to tests] -> D5.2 per-member counts.
- [Implicit ambiguity in trait bodies] -> D2 single implicit `ec` val reached via self-type; any other implicit
  conflict fixed behaviour-preservingly and named.
- [Parallel sub-waves] -> files are disjoint from 5b/5c/5d and HEL-1961; only shared risk is a merge conflict, handled
  at D7.
