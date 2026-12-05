## Context

See proposal.md (Why). Base af2a9bbea; Scala 2.13.15, no `scalacOptions` (`backend/build.sbt`). Measured shapes:

| File | Lines | Shape |
|---|---|---|
| `api/ApiRoutes.scala` | 1198 | imports 1-92, constructor params 93-244 (152 lines), wiring 246-~899, comment 900-914, `val routes` 915-1198 (284 lines) |
| `domain/model/model.scala` | 918 | top-level ids, case classes, sealed traits + companions; no implicit members |
| `domain/model/PipelineStep.scala` | 424 | `trait PipelineStep`, `PipelineExecutionContext`, `object PipelineStep` (Registry 296), `object PipelineStepKind` 347-424 |
| `protocols/sources/DataSourceProtocol.scala` | 653 | case classes + companions 1-458, trait 459-653 |
| `protocols/pipelines/PipelineAnalyzeProtocol.scala` | 459 | case classes + companion 1-337, trait 338-459 |
| `protocols/pipelines/PipelineStepProtocol.scala` | 458 | case classes + `object PipelineStepResponse` 1-304, trait 305-458 |
| `protocols/pipelines/PipelineProtocol.scala` | 451 | case classes + `object RunResultResponse` 1-342, trait 343-451 |
| `protocols/assistant/AssistantProposalToolSchemas.scala` | 655 | one object: ~25 private schema/example vals in dependency order, 5 public `ClaudeTool`s, `enumSchema` |

`ApiRoutes` has six public vals (`resolvedOutputHistoryRepo`, `resolvedNodePayloadHistoryRepo`,
`autoRunTriggerServiceOpt`, `runRegistry`, `insightRenderService`, `pipelineRunService`) plus `routes`; it
`extends Directives with JsonProtocols`, logs via `LoggerFactory.getLogger(getClass)`, takes
`(implicit system: ActorSystem[_])` and defines `private implicit val ec`. No wiring val references `this`.
HEL-1961 (parallel lane) edits none of these files; shared file only `backend/project/test-suite-weights.tsv`.

## Goals / Non-Goals

**Goals:** the eight files and every created file <= 400 lines (aim <= 350); zero behaviour change, proven (D7).
**Non-Goals:** any fix, public rename, format change, trait-linearization change, other sub-waves' or HEL-1961's
files, migrations/SQL/Slick.

## Decisions

### D1 Protocols: move non-implicit top-level declarations only

Top-level request/response case classes and companions move verbatim, in relative order, to new files in the SAME
package (DataSourceProtocol's 458-line block over two files). Trait bodies are not edited: every implicit member, its
order, `lazy`/`private` modifiers and the `extends` clause stay byte-identical (diff proven); the trait file's import
list stays identical. Scala requires a companion in its class's file, so companion-scope implicits cannot drift. Round
1 confirmed: no top-level implicit outside the traits, and no same-named type under the trait files' wildcard imports
(`com.helio.domain._`, `com.helio.domain.model._`), so moving a declaration out of its compilation unit rebinds no name.
`api/package.scala` re-exports by package path (unaffected). `scripts/check-schema-drift/case-classes.mjs` scans
`protocolsDir`; the executor confirms it scans recursively by file content, not by file name.

### D2 Domain model files; text readers stay pointed at the same file

`PanelType`, `OutputKind`, `DataFieldType` (incl. `CanonicalWireValues`, `fromString`) STAY in `model.scala`: they are
read as text by `scripts/check-schema-drift/{panel-types,assistant-scala}.mjs`,
`frontend/.../canonicalFieldTypesDriftGuard.test.ts` and `helio-mcp/.../canonicalColumnTypesDriftGuard.test.ts`, which
therefore need no change. Other groups (ids + auth/token/share types, dashboard types, REST auth, roles/ACL,
pipeline/output types) move to new files in `com.helio.domain.model`; each sealed trait moves with all subclasses and
companion; relative order kept. Collision check (as D1) recorded for each new file's imports (`spray.json._`, etc.).
`PipelineStep.Registry` stays in `PipelineStep.scala` (read by `frontend/.../stepNarrowing.upsertSource.test.ts:310`);
only `object PipelineStepKind` moves to `PipelineStepKind.scala` (object init is lazy per object, order unchanged).

### D3 AssistantProposalToolSchemas: text byte-identical; its readers re-pointed

The private values move verbatim, in dependency order, into package-private helper objects in
`com.helio.api.protocols.assistant` named `AssistantProposal*Schemas` (e.g. `...DashboardSchemas`,
`...PipelineSchemas`, `...PatchSetSchemas`); visibility widens only `private` -> `private[assistant]`. The helper
objects form a DAG (no init cycle). `AssistantProposalToolSchemas` keeps every public/`private[assistant]` member at
the same path (forwarding `val` where moved). Readers re-pointed in this PR (C6), each with a committed red mutation:
- `scripts/check-schema-drift/paths.mjs` + `assistant-scala.mjs`: read the concatenation of every
  `AssistantProposal*.scala` in that package; each of the 10 named schema vals must be found EXACTLY once (0 or >1 is a
  failure naming the file set). Red: rename one val in a helper file -> fails; duplicate one -> fails. Error/help
  strings that name the single file are updated.
- `OutputKindDriftSpec` "keep no hand-written kind list": scans the same file set. Red: insert the forbidden literal
  into a helper object file -> fails (proves it is not vacuous).
New guard `AssistantProposalToolSchemasGoldenSpec`: each public `ClaudeTool` (name, description, input schema
`compactPrint`) and the two reads docs compared byte-for-byte with a fixture generated BEFORE task 2.2 in the lane
worktree at the base (recorded). Red: a one-character change to a description and a forward-reference swap of two
helper vals each turn it red (`.txt`). After a merge from main the fixture is regenerated from the merge-base tree in
a detached worktree, never from the head.

### D4 ApiRoutes: wiring and route tree out, order and text identical

`ApiRoutes` keeps its constructor signature (152 lines, unchanged), `extends Directives with JsonProtocols`, the six
public vals as `val x = <holder>.x` (same instance) and `val routes`. Then:
- **Wiring**: vals 246-~899 move verbatim, in order, into `private[api] final class` wiring holders in `com.helio.api`
  (e.g. `ApiRoutesCoreWiring`, `ApiRoutesAiWiring`), each taking the constructor params/earlier holders it uses plus
  `(implicit system: ActorSystem[_])`; `ec` is `system.executionContext` exactly as base (same instance source). Holders
  are instantiated in `ApiRoutes` at line 246's position, in order. A holder needing a JSON format mixes in
  `JsonProtocols` (see below). `transportFor` and any `private def` move with their users.
- **Route tree**: `val routes`'s expression moves verbatim into `private[api] final class ApiRoutesTree(...)
  (implicit system: ActorSystem[_]) extends Directives with JsonProtocols`, taking the holders and params it reads
  (`import holder._` inside so the tree text is unchanged) and `log`. `ApiRoutes.routes = new ApiRoutesTree(...).routes`,
  still the LAST val evaluated. Any implicit the tree used from `ApiRoutes` (`ec`, materializer) is provided in the tree
  class from the same `system` exactly as base derives it. If the tree file exceeds 400 lines, the tree splits at a
  top-level `concat` argument boundary into a second method/holder, order unchanged.
- **Second JsonProtocols instance**: formats are defined by the same trait code; the executor greps `JsonProtocols`
  and every mixed-in protocol trait for `var`, mutable collections or caches and records none (if any exist,
  escalate). Every sub-router (e.g. `PublicDashboardRoutes`) already has its own instance at base.
- **Logger**: one `log = LoggerFactory.getLogger(getClass)` remains in `ApiRoutes` (same category) and is passed to
  every holder/tree that logs; no new class calls `getLogger(getClass)`.
- **Proof**: textual ordered list of val names as evaluated, base vs head, equal; `val routes` expression body diff
  (base 915-1198 vs the tree, concatenated if split) empty modulo indentation; nothing becomes `lazy`/`def`, nothing
  constructed twice; 39 test `new ApiRoutes(...)` sites compile unchanged.

### D5 Shared rules

Verbatim moves copy base line ranges with `git show af2a9bbea:<path>` (recorded in `evidence/split-method.txt`). No
public symbol renamed; importer edits listed. Files touched only for imports stay <= 400 lines. No test file split.
Comment/README pointers naming moved types (e.g. `api/protocols/assistant/README.md` "Holds:", code comments pointing
at `model.scala`) updated.

### D6 Weights and merge

Add a weights row for the golden suite only. Merge origin/main BEFORE the final gate (keep both sides' rows),
regenerate the golden fixture per D3, re-run affected proof.

### D7 Proof

1. Baseline before any move: `sbt testFull` in exact-partition shards (each well under 600 s), `nice -n 19`,
   `-J-Xmx3g`, `test-reports` moved aside before each run, XML counts cross-checked with ScalaTest's summary; record
   per-suite counts, sorted full names, (name, outcome).
2. After: same shards; name and (name, outcome) diffs empty except the golden suite (known flakes re-run, recorded).
3. Verbatim: per original, multiset of non-blank lines = new files' lines minus listed added lines; trait-body diffs
   empty (D1); route-tree diff and init-order list (D4).
4. Readers/JSON: `npm run check:schemas` (+ its selftest) green; frontend `canonicalFieldTypesDriftGuard` and
   `stepNarrowing.upsertSource` tests and frontend seam tests green; `npm --prefix helio-mcp test` green;
   `OutputKindDriftSpec` green; re-pointed reader red runs committed (D3).
5. `npm run check:scala-quality`, pre-commit hook, compile with no new warnings.
6. e2e smoke: small Playwright set (2 workers) on lane servers with the lane-private DB (sources, pipelines/analyze).

## Planner Notes

- Self-approved: no spec delta (`skip_specs: true`); file names within D1-D4 left to the executor under these rules.
- Wiring holders over traits-with-abstract-members: keeps evaluation order explicit and checkable.
- If a split would force changing a public member, the constructor, or a format, the executor escalates.

## Gate-Chain Implications Checklist

Hook-invoked script touched: `scripts/check-schema-drift.mjs` (via `npm run check:schemas` in `.husky/pre-commit`) and
its modules `scripts/check-schema-drift/{paths,assistant-scala,assistant-parity}.mjs`. Only the reader's file set
changed (the `AssistantProposal*.scala` set instead of one file, exactly-once per schema val).

**What does it execute?** `node scripts/check-schema-drift.mjs`: pure Node file reads (`readFileSync`/directory scans)
of `schemas/`, the Scala protocol sources and a few TS files, then string/regex comparison. No child process, no git
command, no network.

**What environment does it inherit, and from where?** The Husky pre-commit shell's environment (npm run). It reads no
environment variable; paths are derived from its own file location (`import.meta.url`), not the cwd or GIT_* vars.

**Does it write anything outside its own sandbox?** No. It writes nothing at all (grep of the entry and modules finds
no write, mkdir, exec or spawn call); it only prints and sets an exit code.

**Does it behave differently from a linked worktree than from a main checkout?** No. Paths resolve from the script's
own directory, so in a linked worktree it reads that worktree's files; it never consults `.git`. The isolation run
(`test-gate-in-isolation.sh`, hook-shaped env from a linked worktree) passed: evidence
`.concertino/runs/HEL-1983/evidence/.concertino/gate-chain-isolation-evidence/scripts__check-schema-drift.mjs.md`.

**What happens on its first run?** The same as every run: it reads the current tree and passes or fails; there is no
cache, state file or initialisation step.
