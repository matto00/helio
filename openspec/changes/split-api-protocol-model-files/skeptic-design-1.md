## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (base; the change dir is untracked planning only).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-api-protocol-model-files/HEL-1983`.
- Line counts: `wc -l` matches the ticket exactly (1198/918/655/653/459/458/451/424, total 5216).
- Protocol file shapes (D1): confirmed. Top-level case classes and companions come first, then the trait: DataSourceProtocol trait at 459, PipelineAnalyzeProtocol at 338, PipelineStepProtocol at 305, PipelineProtocol at 343. The only top-level items outside the traits are `import`s: no top-level `implicit`/`val`/`def`/`private`. The trait bodies hold every format. Each trait file fits in 400 lines once the classes leave (the largest is the DataSourceProtocol trait: 195 lines plus imports). The DataSourceProtocol class/companion block is 458 lines, so it needs two files, and D1 already allows for that.
- Name-precedence risk (a declaration moved out of a compilation unit drops below wildcard imports): I listed every top-level type in the four protocol files and found no same-named type in `com.helio.domain` (package.scala) or `com.helio.domain.model`, which are the wildcard imports of the trait files. Zero hits, so there is no silent rebinding for D1.
- `model.scala`: `grep -c implicit` returns 0, so the "no implicit members" claim is true. Its only imports are `SchemaField`, `java.time.Instant` and `spray.json._`.
- `PipelineStep.scala`: `object PipelineStepKind` spans 347-424 (78 lines) and `Registry` stays at 296, so 346 lines remain.
- `api/package.scala` re-exports refer to `protocols.pipelines.X` by package path. A move within the same package keeps them valid.
- `build.sbt` has no `scalacOptions`, so there are no fatal-warning or unused-import traps.
- **ApiRoutes facts (D4)**: I checked these against the file and they are partly wrong. Details are in CR2 and CR3.
- **Textual readers of these files**: I searched the whole repo for tests and scripts that read these paths. Details are in CR1.

### Verdict: REFUTE

### Change Requests

1. **The design never accounts for the tests and scripts that read `model.scala` and `AssistantProposalToolSchemas.scala` as text. D2 and D3 as written break them, and one of them goes silently vacuous.** Every reader I found at the base:
   - `scripts/check-schema-drift/paths.mjs:15-18,38-41` sets `modelScala` and `assistantToolSchemasScala`. `assistant-scala.mjs:45,97-104` extracts `val <Name>: JsObject = JsObject(` from that ONE file for 10 named vals (`DashboardProposalSchema`, `ProposalPanelSchema`, `PipelineProposalSchema`, `PipelineProposalSourceSchema`, `PipelineProposalStepSchema`, `PipelineProposalOutputSchema`, `CombinedProposalSchema`, `PatchSetSchema`, `EditSchema`, `EditTargetSchema`; see `assistant-parity.mjs`). `assistant-scala.mjs:165-181` also reads `object OutputKind {`/`fromString` out of `model.scala` by hard-coded path. `panel-types.mjs:42-48` reads `PanelType.fromString` … `def asString(t: PanelType)` out of `model.scala`. If D3 moves those vals into helper objects, or D2 moves `PanelType` or `OutputKind` out of `model.scala`, `npm run check:schemas` (a D6.4 proof item) fails. Keeping the 10 vals in place is not an option either: `AssistantProposalToolSchemas.scala` would still be over 400 lines. So the drift scripts must change in this PR.
   - `frontend/src/features/sources/types/canonicalFieldTypesDriftGuard.test.ts:28-31` and `helio-mcp/src/tools/canonicalColumnTypesDriftGuard.test.ts:29-32` read `DataFieldType.CanonicalWireValues` and `fromString` out of `model.scala` by path. The helio-mcp suite is not in the D6 proof at all.
   - `backend/src/test/scala/com/helio/domain/model/OutputKindDriftSpec.scala:135-136` asserts that `AssistantProposalToolSchemas.scala` `should not include "\"timeline\", \"markdown\""`. If the output-kind schema text moves to a helper file, this guard passes vacuously and the full-suite name/outcome diff in D6 cannot detect that.
   - `frontend/src/features/pipelines/state/stepNarrowing.upsertSource.test.ts:310` parses `Registry` out of `PipelineStep.scala`. It is safe only if `Registry` stays in that file, as D2 implies; say so explicitly.

   **Required:**
   - For each declaration a reader parses (`PanelType`, `OutputKind`, `DataFieldType` and its `CanonicalWireValues`, the 10 schema vals, `PipelineStep.Registry`), the design must say whether it stays in its current file or the reader is re-pointed in this PR.
   - Re-pointing the drift scripts, both jest drift guards and `OutputKindDriftSpec` is in scope. Each re-pointed reader needs a red-by-mutation proof that it is still live after the move, committed as `.txt` under C12. This matters most for `OutputKindDriftSpec`'s negative `should not include`, which would scan every file that holds the schema text.
   - Add `npm --prefix helio-mcp test` (or the narrowed drift-guard test) and the two frontend drift-guard tests to D6 and tasks 3.3.
   - Update the error and help strings in the drift scripts that name `model.scala` / `AssistantProposalToolSchemas.scala`.

2. **D4 cannot meet the 400-line AC with the route tree inside `ApiRoutes`, so "if it must move" is not a decision.** At the base, the constructor parameter list is lines 93-244 (152 lines) and `val routes` is lines 915-1198 (284 lines). Those two alone total 436 lines before any import, class header or wiring instantiation. The route tree therefore must leave `ApiRoutes.scala`, and D4 has to specify how:
   - Name the holder for the tree. If it is a `private[api]` class, its construction and its position in the init order must be stated.
   - The tree uses `entity(as[...])` and `complete(...)` marshalling, so its new home must mix in `Directives with JsonProtocols`. That creates a second JsonProtocols instance. State it, and argue that every format is identical: the same trait definitions with no per-instance state. The same question applies to any wiring val that uses a JSON format.
   - Say how the implicit `system`, `ec` and `mat` reach it.
   - The tree logs (`log.error` at 999 and 1034 in base numbering), so its logger must still be named for `ApiRoutes`.
   - How "byte-identical route tree" is proven when the enclosing class changes: a text diff of the `val routes` expression body.
   - Whether the new file stays at or under 400 lines with its own header and imports. 284 lines plus a parameter list may not fit; if it doesn't, the tree must split at a stated `~`/`concat` boundary with the order proven.

3. **The D4 public-member inventory is wrong.** `ApiRoutes` has six public vals plus `routes`, not five. `resolvedNodePayloadHistoryRepo` (line 274) is missing from D4's list. Since "public signatures stay identical" is an AC, the design must keep it public on `ApiRoutes` as the same instance. The Context table's ranges also overlap ("wiring 246-914" against "routes tree 900-1198"). The real boundaries are: wiring 246-~899, comment 900-914, `val routes` 915-1198. Correct the table so the executor's "ordered val list" and "route-tree diff" anchor on the right ranges.

### Non-blocking notes

- D1 rationale: moving a declaration out of its compilation unit lowers its binding precedence below wildcard imports. I checked that this has no effect on the protocol trait files (no collisions). D2 should still record the same collision check for every new model file's wildcard imports (`spray.json._`, and any `com.helio.domain._` an importer uses).
- D4's "init-order list as executed": a textual ordered list of `val` names (base vs head) is the practical proof. Say it is textual. Also note that no wiring val references `this`; a grep found none, which supports the class extraction.
- D3: task 2.1 runs before 2.2, so the golden fixture can be generated at the base head in the lane worktree itself. A second detached worktree plus sbt compile is only needed for the post-merge regeneration.
- `api/protocols/assistant/README.md` "Holds:" lists files. It is not enforced, but should list the new helper objects. Several code and TS comments point at `model.scala` for types that will move. Update the pointers you can; they are delivery artifacts too.

Verdict: REFUTE
