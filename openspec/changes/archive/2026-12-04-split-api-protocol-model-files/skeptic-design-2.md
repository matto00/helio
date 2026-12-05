## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63. This is the base; the change dir holds untracked planning artifacts only. I checked everything against the live tree, not against the design's own claims.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/split-api-protocol-model-files/HEL-1983`.

#### Round-1 CR1 (text readers) is resolved

I ran `git grep` across scripts, backend tests, frontend, helio-mcp and e2e for each file name. Every reader of the eight files is accounted for:

- **`model.scala` readers**
  - `panel-types.mjs` uses `extractBetween("def fromString(s: String)", "def asString(t: PanelType)")`. PanelType's `fromString` is at 152 and is the first `fromString` in the file; `asString` is at 162.
  - `assistant-scala.mjs:165-181` reads `object OutputKind {` (473).
  - `canonicalFieldTypesDriftGuard.test.ts:28-35` and the helio-mcp `canonicalColumnTypesDriftGuard.test.ts:29-32` read `CanonicalWireValues` (349).
  - D2 keeps PanelType, OutputKind and DataFieldType in `model.scala` and keeps relative order, so these readers stay valid unchanged.
  - Feasibility of `model.scala` <= 400: PanelType is lines 132-182, DataFieldType 281-372 and OutputKind 473-518, about 190 lines combined. The other ~700 lines (ids, auth/token/share, dashboard, REST auth, roles/ACL, pipeline/output/alert/audit/agent types) are movable groups. Reaching <= 400 is feasible.
- **`AssistantProposalToolSchemas.scala` readers**
  - `assistant-scala.mjs` uses regex `extractValBody` over a comment-stripped source, keyed on `val <Name>: JsObject = JsObject(`. A concatenation of `AssistantProposal*.scala` with an exactly-once check works with it: `enumSchema(` is matched as text inside each val body, so it does not matter where the def lives.
  - The glob correctly excludes the package siblings `AssistantProtocol.scala` and `AssistantStepSchemas.scala`.
  - `OutputKindDriftSpec:135-136` is re-pointed with a red-by-mutation proof.
  - The other test readers do not read Scala text, so they need no change. `PatchSetTargetKindsSchemaGuardSpec` reads `schemas/patch-sets/*.json` and the `assistantTools` objects. `AssistantProposalToolSchemasOutputConfigSpec:186` reads a JSON schema.
  - The `.scala` names in `PatchSetTargetKindsSchemaGuardSpec`'s `withClue` strings are cosmetic.
  - The only cross-file members are `InsightNewPipelineReadsDoc` and `InsightExistingPipelineReadsDoc` (`private[assistant]`, used only in-file). D3's forwarding rule covers them.
- **`PipelineStep.Registry`** stays in `PipelineStep.scala`, as D2 says. Only `object PipelineStepKind` (347-424) moves.
- **Protocol files:** `scripts/check-schema-drift/case-classes.mjs:19` uses `readdirSync(protocolsDir, { recursive: true })`, so the D1 moves are still scanned. Its duplicate-class guard would catch a class left in both files.
- **Proof coverage:** D7.4 and task 3.3 add helio-mcp, both frontend drift guards and the drift-script error/help strings.

#### Round-1 CR2 (ApiRoutes feasibility) is resolved

I extracted the identifiers of the route tree (915-1198) and matched them against the constructor params (48 names) and the class-body members (110 vals/defs):

- The tree uses 12 constructor params (`dashboardRepo`, `panelRepo`, `dataSourceRepo`, `connector`, `userRepo`, `userPreferenceRepo`, `pipelineRepo`, `dbContext`, `pipelineRunGuardConfig`, `productTelemetryConfig`, `payloadHistoryConfig`, `draftPreviewConfig`).
- It uses about 85 body members, including `log` and the public `resolvedNodePayloadHistoryRepo`, `insightRenderService` and `pipelineRunService`. It does not use `transportFor`.
- 900-914 is comment only, so the tree has no hidden local definitions.
- `ApiRoutesTree(params, holders, log)(implicit system)` with `import holder._` therefore keeps the tree text intact.

Size: ApiRoutes imports are package wildcards (89 import lines over about 60 packages). The tree file is about 284 lines of tree, about 35 import lines and about 20 header lines, roughly 340, with a stated split fallback. `ApiRoutes` keeps imports for the constructor types plus 152 lines of params, holder construction, 6 forwards and `routes`, comfortably under 400.

Implicits and statelessness:
- The tree uses Futures (`flatMap`/`map`/`Future.sequence`), so it needs `ec`.
- `ec` (`system.executionContext`) and `mat` (`SystemMaterializer(system).materializer`) come from the same extension/dispatcher instances when re-derived from the same `system`.
- I grepped `JsonProtocols.scala` and `api/protocols` for `var|mutable|TrieMap|Atomic*|ConcurrentHashMap`. The only hits are method-local `mutable.Map` builders inside format `write`s. A second instance holds no state.

Logger: wiring logs at construction (`log.warn` at 360, 493, 526, 739, 819, 840, 859, 881) and the tree logs at 999 and 1034. D4 passes the single `ApiRoutes` logger to every holder and the tree. `ApiRoutesAclAndMeSpec:115` captures `LoggerFactory.getLogger(classOf[ApiRoutes])`, which corroborates this.

`this` usage in `ApiRoutes`: comments only. Nothing nested (no object/class/lazy) in the class body. The only production constructor site is `Main.scala:251`.

#### Round-1 CR3 (inventory and ranges) is resolved

- Public vals are at 271, 274, 281, 384, 489 and 533, plus `routes` at 915. That is six vals plus `routes`, as the revised design lists.
- `runRegistry` and `pipelineRunService` have inferred types; a forward of the form `val x = holder.x` infers the same type.
- The ranges table now reads wiring 246-~899 (actually 246-898), comment 900-914, routes 915-1198. That is correct and non-overlapping.

#### New soundness review

- **Name precedence:** moving a declaration out of a compilation unit, or into a nested wildcard `import holder._`, either errors loudly (an ambiguity with inherited `Directives`/`JsonProtocols` members, or an implicit ambiguity) or shadows an outer wildcard in the intended direction.
  - The only silent-rebinding path is a new file's wildcard import (e.g. `com.helio.domain.steps._` for `PipelineStepKind.scala`, or `spray.json._` for model files). D2 requires and records the collision check for these.
  - I spot-checked spray-json's exported names against the model type names: no collision.

### Verdict: CONFIRM

### Non-blocking notes

- **`OutputKindDriftSpec` test title:** when the test is re-pointed, keep its title (`keep no hand-written kind list in AssistantProposalToolSchemas.scala`). C4's name diff allows only the golden suite to differ.
- **`model.scala` ordering trap:** a comment at `model.scala:175-181` records a binding ordering rule. No `def fromString(s: String)` may appear before PanelType's, because `panel-types.mjs` takes the first occurrence. D2's "relative order kept" preserves this. The executor should not reorder groups that stay in `model.scala`.
- **Holder `ec`/`mat` visibility:** keep them `private`. Otherwise `import holder._` in the tree brings a second implicit `ExecutionContext` into scope. That is a loud compile ambiguity, but it is avoidable churn.
- **Holder construction lists:** the argument lists in `ApiRoutes` can be long if formatted one per line. Budget for this; the estimate above still leaves room.
- **Pointers:** D5's pointer updates should include `AssistantProtocol.scala:14` (it names `AssistantProposalToolSchemas.scala`) and the `.scala`-named messages in `check-schema-drift.mjs:29,45` and `assistant-parity.mjs:187,191`.
