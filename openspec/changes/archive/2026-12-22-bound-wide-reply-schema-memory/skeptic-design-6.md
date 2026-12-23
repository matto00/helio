## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6. The change dir is untracked and there is no code diff yet. Read in full:
ticket.md, proposal.md, design.md, specs/source-read-limits/spec.md, tasks.md, workflow-state.md (RESOLVED_ESCALATIONS 1-8
treated as decided), skeptic-design-5.md, driver brief p2215.txt lines 24-96. Planning evidence was read line by line: probe7/8/9
source and output under `.concertino/scratch/HEL-2215/` in the main checkout. No compile probe and no servers. Every claim below
was checked against the live tree at that SHA.

### What I verified (with evidence)

**Round-5 change requests.**

| Round-5 CR | Status | Evidence |
| -- | -- | -- |
| 1. In-request run claim (C3) | Resolved by D3d option (a). | `ProposalCreateOps.scala:90` is the only `submit(` reached from a request that can open a unit. The other `submit(` callers (`PipelineRunSubmitRoutes:28`, `DraftSaveService:174`, `HookTriggerService:74`, the scheduler and the auto-run firer) open no unit, so they stay unchanged. Proposal, combined (`CombinedProposalService:144`), first-run (`FirstRunDashboardService:141`) and assistant pipeline/combined apply (`AssistantProposalOutcomeService:141/:145`) all reach `finishPipeline`. The sink budget also governs the node-level secondary holds (`EngineTreeWalkOps:206`), so the walk's secondaries are zero-wait too. `WeightedReadPool.acquire` with zero wait grants at once when capacity is free (`DefaultReadPools.scala:45`) and refuses otherwise (`:56`). Because `groupClaim = min(sum, capacity)` (`EnginePreReadOps:110`), a granted zero-wait group claim never queues a root inside the unit, so `boundsInUnitWait = false` on a `perClaim` budget cannot cause an unbounded in-unit wait. |
| 2. C4 counts run rows | Resolved (tasks.md lines 8-10, task 1.2). | |
| 3. D3b spec injection and widening | Partly resolved: the pool injection (`rowsPoolOverride`) and the Sleeper apply in 4.2 are in. The route matrix is wrong (CR2 below). | |
| 4. Clerical | Resolved. | Row 12 now reads `PatchSetRoutes:42` / `:51` = apply / preview, and the live tree agrees (`:42` `patchSetApplyService.apply`, `:51` `preview`). Nested row: `ProposalCreateOps:22` `.create(` is confirmed. |

**Q1. D4 splice byte identity.**
- Probe 7 is real and matches the design: `NORMAL ... identical=true` (both notice states), `EMPTY identical=true`, Sleeper 64,668,525 bytes with the same SHA `7461ea68…` (probe7 output lines 289-292, 338). It proves ONE shape only: the infer response `InferredSchemaResponse`. It uses a fixed marker `"fields":[]` on an empty-fields shell (probe7 source :27-32), not a placeholder token.
- No probe covers the other shapes: refresh, the create/edit envelope (`CreateSourceResponse`: `source.inferredSchema` from `fromDomain` plus top-level `inferredSchema.fields`, `DataSourceRequestModels.scala:53-73`), the apply's `sources[].inferredSchema`, or combined apply's nested `pipeline.sources[].inferredSchema` (`CombinedProposalProtocol.scala:25-28`). The plan relies on the specs in 4.2 and D4c for those shapes.
- For the chunked apply, the mechanism is feasible. `RunResponseMarshalling.pieces` (`:38-74`) walks `JsObject` fields by key. Replacing a value with a marker leaves the key set, and so the order, unchanged. A splice at `open(value)` can therefore be byte-identical.
- Two gaps (CR3). (a) The strict-shell "unique placeholder token" is printed inside a shell that holds user-controlled strings (source name, config, `pagingNotice`). The design does not say what makes the token collision-proof. (b) Combined apply's nested path is in no byte-identity spec: task 4.2 lists infer, refresh, create, config edit and proposal apply, and D4c covers "an apply".
- Can the planned specs fail? Yes, for the shapes they name: a SHA comparison against today's `compactPrint` fails on any key-order, escaping or omitted-`None` slip.

**Q2. `Content-Length` by a counting pass.** Sound. The writer prints immutable `Vector`s through fixed `jsonFormat4`/shell formats. A ≤4-entry spray `JsObject` keeps insertion order, so two passes print the same bytes. A count needs only one element's bytes at a time. Pekko fails a `Default` entity whose stream length differs from the declared length, which turns any nondeterminism into a loud failure rather than a silent corruption. There is no `encodeResponse` anywhere in `backend/src/main/scala` (git grep), so no compression changes the framing. Cost: a second CPU print of up to 117 MiB on Sleeper create/edit. It is not a memory cost.

**Q3. D3d coverage.** Every in-request run sits behind `finishPipeline` (above). Runs outside requests keep `TruncationSink`'s selection at `PipelineRunExecutor:133-135`. The design does not name the plumbing: `submit` has no budget parameter today. Task 3.2c's "a run started inside a request with an open unit" implies a new parameter on `submit`/`createPipeline`. A competent implementer can add it, so this is only a note. **However, D3d is not the only later waiting acquisition inside one HTTP request (CR1).**

**Q4. D7 and D8 against today's code.**
- D7. `upsertInferredSchema` (`DataSourceWriteOps:147-155`) writes `(inferred_schema, updated_at)` and re-reads the full row in user context. The column mapper writes `_.toJson.compactPrint` and reads `parseJson.convertTo` with `schemaFieldJsonFormat` (`DataSourceRepository.scala:241-243`; the import is at the top of the file). Written values are canonical by `SchemaField`'s `require`, and read only canonicalises types and keeps a boolean `nullable`, so written equals read-back. Probe 8 confirms this through a real jsonb round trip: `vectorsEqual=true`, identical SHAs for normal and Sleeper create and edit (probe8 output 315-316, 325-326). Every other field, `pagingWarning` included, still comes from the projection. Nothing is lost.
- D8 baseline. Today (`RunSucceededWritesChain:268-280`) the read is system context with an `owner_id` filter (`DataSourceReadOps:111-116`); the write is user context for the owner's run (`PipelineLastRunOps` `updateLastSourceSchema`) and system context for an editor's. Under user context the owner's RLS view of `data_sources`, with the explicit `owner_id = owner` predicate, gives the same rows as the system read. Under system context the two are identical. The column is `JSONB` (`V85__pipeline_last_source_schema.sql:13`), so the stored text is jsonb-normalised either way. I checked probe 9's statement (source :33-46) against `schemaFieldJsonFormat.read` (`PipelineAnalyzeService:88-110`) and `canonicalizeLegacy` (`model.scala:145-150`): the legacy mapping, the unknown-type → `string` rule, the boolean-only `nullable`, ordinality order, empty → `[]` and missing/not-owned → `[]` all match. A missing `name` key gives `jsonb_typeof(NULL) IS DISTINCT FROM 'string'`, so no write, which matches today's `NoSuchElementException` → `recoverWith`. All 14 cases plus Sleeper are identical (probe9 output 315-337). Requirement for the executor: the SQL version must keep the `recoverWith` around a DB error. D8 says this only for parse failures.
- **D8 root read: one behaviour is lost (CR4).** Today `resolveAllRootDataSourcesInternal` (`PipelineRunSupport:130-134`) maps every root through `rowToDomain`, which parses `inferred_schema` with the throwing mapper. A root whose stored schema does not parse therefore FAILS the run today. With the projection read the run no longer parses it and succeeds (then writes no baseline). Probe 9's four "parse fails" cases tested the baseline function alone, never a run over such a row. D8 claims "a run's outputs, rows and stored run record unchanged". Task 4.2b says "over probe 9's edge corpus … Not identical: stop", and the owner's ruling says "stop if not byte/behaviour-identical". Run literally, 4.2b will stop the lane on the parse-failure rows.

**Q5.** See the table above.

**NEW: C3 and the spec's one-unit rule are broken on the converse route (row 16).** `ClaudeClient.sendWithTools` runs every same-hop `tool_use` block concurrently (`AssistantToolExecutor.scala:72-76`, `:93`: "executes every same-hop `tool_use` block concurrently via `Future.traverse`"). Row 16 opens "a unit per tool call". Two same-hop `propose_pipeline`/`propose_combined`/`propose_patch_set` calls with inline REST roots therefore open two units in one HTTP request. The second takes its WAITING up-front claim (up to 10 s) while the first unit holds capacity. That is exactly the wait-while-holding that C3 forbids ("Within one HTTP request only the first rows-pool acquisition … may wait"), the same class as round-5 CR1. It also contradicts the spec ("Each HTTP request SHALL use at most one schema unit", spec.md line 36). Sequential hops open several units too, without the wait.

**Test matrix (CR2).** Task 3.5 requires each of proposal apply, patch-set apply and assistant PATCH apply to fail "against a variant whose run claim waits while the unit holds capacity". Patch-set apply starts no run: there is no `submit`/run service in `services/patchsets`, and `PatchSetApplyForward:84-88` creates a pipeline summary only. The assistant patch apply goes through `patchSets.apply` (`AssistantProposalOutcomeService:170`). On those two routes that red cannot fail for the right reason. Meanwhile the routes that do run inside the request (combined apply, and assistant pipeline/combined apply through `pipelines.write`/`combined.write`) have no D3d spec.

**Coverage table.** All 16 rows plus the nested row match the round-5 compiler-derived list, with the clerical fixes confirmed. Patch-set apply's `resultingState` (`PatchSetApplyForward:62/:72`) carries `DataSourceResponse` only for `createStatic` and metadata updates, never a fresh REST inference, so "work-scoped" is right for row 12. Assistant apply returns outcome links only (`AssistantProposalOutcomeProtocol.scala:13-26`) and first-run returns ids only (`FirstRunDashboardService:150-158`), so "work-scoped" is right for rows 14 and 15.

**Stop points and retained sizes.** Every probe uses retained sizes (4 × `System.gc`). The design says so (Context: "a lower bound of the peak"). Task 1.2 requires PEAK measurement with the real code, at least 1.10 × (C2), with stop points C1 and C4, so the planning figures are not used as the fit. That is honest. Two caveats, both leftovers (below): probe 9's "128.2 MiB run rows" is added arithmetically, not loaded; and probe 9 omits the pipeline-create step inside the apply.

### Verdict: REFUTE

The owner's round-6 decisions (D4/D4c streaming, D7, D8, D3d) are implemented soundly in substance. Round-5 CR1, CR2 and CR4 are resolved. Four narrow defects remain in covered paths:
- C3 is broken on the converse route.
- A required red cannot fail on two routes, while two routes that do run in-request are untested.
- The token's collision-proofing is not specified, and combined apply is missing from the byte-identity specs.
- A D8 behaviour change is unacknowledged, and the lane's own stop rule will trip on it.

None changes the architecture. Each is a one-paragraph artifact fix.

### Change Requests

1. **C3 on the converse route (D3, D3a row 16, spec line 36, task 3.5).** Same-hop tool calls run concurrently (`AssistantToolExecutor:72-76`), so one converse request can hold one tool-call unit while another waits for its up-front claim. Specify one of these:
   - (a) A tool-call unit opened while another unit of the same converse request is open takes its up-front claim zero-wait (refused busy at once).
   - (b) Tool-call units in one request are serialised.
   - (c) Another rule that keeps C3 literally true.

   Then amend spec line 36 ("at most one schema unit") to say that the converse route uses one unit per tool call under that rule. Add a 3.5 spec: two same-hop inferring tool calls, the second's claim does not wait while the first holds. It must fail against a waiting variant.
2. **Fix the D3b/D3d spec matrix (task 3.5).** The "run claim waits" red applies only to routes that run inside the request: proposal apply, combined apply, and assistant pipeline/combined apply. Remove it from patch-set apply and assistant patch apply, which start no run (they keep the phase-release red). Add the D3d red (same injected pool in unit and engine) for combined apply and for the assistant pipeline apply.
3. **Make the D4 splice collision-proof and cover every nesting (D4, D4c, tasks 3.3, 3.2b, 4.2).**
   - The strict-shell placeholder is a per-response random nonce, and the writer asserts it occurs exactly once per spliced array. Otherwise it fails loudly, never emitting a misplaced array.
   - Add a spec whose shell holds a string value equal to a token-shaped literal (e.g. the source name).
   - Add combined apply (nested `pipeline.sources[].inferredSchema`) to the byte-identity specs in 4.2 and D4c, and name both create/edit arrays (`source.inferredSchema` and top-level `inferredSchema.fields`) in the create/edit byte spec.
4. **D8 root read and unparsable stored schemas (D8, task 4.2b).** Today a root whose `inferred_schema` does not parse fails the run at `PipelineRunSupport:132` (the throwing mapper at `DataSourceRepository.scala:241-243`). With the projection it runs. State this difference and choose one:
   - (a) Keep it identical: the projection read also evaluates, in SQL, the same shape predicate D8's baseline uses (the `ok` CTE), and fails root resolution as today when it is false.
   - (b) Record it as an accepted difference, stated in D8 and excluded from 4.2b's "Not identical: stop".

   Without one of these, 4.2b's literal stop will fire on probe 9's four parse-failure rows.

### Leftovers (owner ruling: not defects of this design, for the follow-up)

- **The pipeline create inside every apply parses each root's stored schema twice, uncharged.** The calls are `PipelineCreateWrites.checkRootsReadOnly` (`:103`, `findByIdOwned`) and `lookupOwnedRoots` (`:171`, `findByIdOwned`, retained through `createTransactional`'s analyze). The cost is the same as the run root read that D8 removed: probe 8 measured that read at 389.8 MiB peak, 428.8 × 1.10, with the response's held vectors alive. Probe 9's "apply one stage" omits this step, so D3d's "a Sleeper apply fits an empty pool" holds for pool accounting only. The real heap peak of a Sleeper apply is higher than the 256.2 MiB stated in Context and Risks. Task 1.2's real-code one-stage measurement WILL include it: the executor should record it here and not count it toward C4, as tasks.md lines 8-10 direct.
- `createRest` still returns `CreateSourceResponse` DTOs, and the apply keeps `csr.source` (`ProposalResolveOps:123`) in `ResolvedSource` through the run. That is `Vector[InferredFieldResponse]` response objects (probe 6: about 23 MiB on Sleeper) held beside the D2 `heldBytes`, which assumes none exist. The executor either carries domain vectors instead, or measures and charges them in 1.2.
- These two were already listed: other reads of a wide source's row parse `inferred_schema` uncharged; the create/edit envelope carries the schema twice.

### Non-blocking notes

- D3d plumbing: name the new parameter on `PipelineRunService.submit`/`createPipeline`, required rather than defaulted, so the compiler lists the in-request callers.
- D8: keep `recoverWith` around the SQL statement for DB errors, not only for parse failures.
- With a zero-wait sink budget, an in-request multi-root apply whose combined root claims exceed the pool's capacity (`groupClaim` capped at capacity) is now always refused busy, because the request already holds its up-front claim. Today it could wait for an empty pool. This is within CR1(a)'s accepted trade-off. Worth one sentence in Risks.
- The fairness rule means a zero-wait claim is also refused when an aged waiter is queued, even with free capacity (`DefaultReadPools.scala:44`). This is expected busy behaviour.
- The probes' measurements are reproduced in the design accurately. I checked every figure in the Context table against probe 7, 8 and 9 output.
