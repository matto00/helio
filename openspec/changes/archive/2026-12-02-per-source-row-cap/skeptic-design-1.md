## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `aa05383c4e199e9897f770e60bce6a84a6a831d1`. The change dir is untracked, so the artifacts were read from
the working tree. Owner rulings 1-4 (2026-12-02) are taken as binding and were not reopened.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=feature/per-source-row-cap/HEL-1012`.
- `MaxRunRows = 1000` is defined once, at `InProcessPipelineEngine.scala:117`. Its readers are engine `:229/:824/:842`,
  `PipelineRunQueries.scala:215`, `PipelineRunSupport.scala:63`, `CreateSourceEnvelope.scala:80-93` and a doc comment at
  `DataSourceProtocol.scala:248`. That matches design Context. `git log -S"val MaxRunRows"` shows only HEL-861 (7f29402e2),
  so the cap has always been 1000 and D7's legacy default of 1000 for persisted entries is correct.
- The body read is `RestRequestIssuer.scala:88`
  (`toStrict(timeout, RestResponseReads.maxStrictBytes(system))` then `utf8String.parseJson`). An oversize body ends in
  the `.recover` and becomes `Request failed`. The unpaged engine fetch materializes every row before
  `all.take(maxRows)` (`RestApiConnectorDriver.scala:273-276`). The engine then maps rows with `detectMapPaths` and
  `jsRowToRow` (`InProcessPipelineEngine.scala:836-838`).
- SQL is bounded only by `stmt.setMaxRows` (`SqlConnectorDriver.scala:206`). Values are read with an unbounded
  `rs.getString` (`:226`).
- The decode path: `DataSourceConfigCodec.decodeRest` calls `RestApiConfigPayload.toDomain` (`DataSourceConfigCodec.scala:65`),
  and `decodeSql` calls `SqlSourceConfigPayload.toDomain` (`:85`). When `decodeRest` returns `Left`,
  `DataSourceRepository.rowToDomain` (`:64-74`) puts the `__malformed__` sentinel in place of the stored config.
  `toDomain` already validates `pagination` and `rateLimit` (`DataSourceProtocol.scala:573-600`), so it is not type-only today.
- Write paths, by grep: `SourceService` `:84,:131,:156,:319,:342,:365,:379`; `PipelineRootWrites` `:68/:70` (inline roots go
  through `sourceService.createSql/createRest`); `PipelineRootDryRun` `Spec.Sql/Spec.Rest` → `dryRunSqlSchema/dryRunRestSchema`;
  `PipelineProposalAnalyze` `:271,:318`; `PipelineProposalService` `:160,:310,:323,:477,:682`; `ProposalRateLimit`;
  `RestEphemeral:14`; `AssistantToolExecutor` `:202,:240`. There is no source config update path:
  `UpdateDataSourceRequest(name: Option[String])` (`DataSourceProtocol.scala:164`), and `DataSourceService.update` (`:599-624`)
  copies only `name`.
- helio-mcp forwards fields explicitly: the `pipelinesHandlers.ts:103-113` sql case and
  `helioApi/sources.ts:254-270` (`createSqlDataSource`) project fields by name, so any field they do not name is dropped.
  `AssistantProposalToolSchemas.scala:206` lists the REST config keys, including `rateLimit` (HEL-597 updated it).
- Heap method precedent: `RunPathHeapSpec` samples used heap after a double GC at node boundaries
  (`RunPathHeapSpec.scala:37-53`). `RunLimits` is a per-run 192 MB share (`RunLimits.scala`), and the D4 rule follows that model.
- File sizes (`wc -l`): engine 1015, model 1003, DataSourceProtocol 833, SourceService 529, PipelineProtocol 452 (as D8
  states). D8 leaves out PipelineProposalService 711 and AssistantProposalToolSchemas 655.

### Verdict: REFUTE

Most of the plan is sound: D1 (one home), D7 (per-read cap and legacy default), D9 (contracts and seam) and D10 (red tests and
mutations). Five defects block implementation.

### Change Requests

1. **D2 and D3 contradict each other at the decode boundary.** D2 adds the range validators to `RestApiConfigPayload.toDomain`
   and makes `SqlSourceConfigPayload.toDomain` return `Either`. But `decodeRest` calls that same `toDomain`
   (`DataSourceConfigCodec.scala:65`), and so does `decodeSql` (`:85`).
   - Done as D2 is written, a stored `rowCap: 25001` turns into the `__malformed__` sentinel (`DataSourceRepository.scala:64-74`).
     The run then fails with a connector-resolution error rather than one naming the source and the ceiling, so the spec
     scenario "A stored value above the ceiling fails the read loudly" cannot be met.
   - `decodeSql` would also have to handle a `Left` it currently has no branch for.
   - Required: say exactly how decode stays type-only. For example, a separate stored-decode function or validators split
     into type-parse and range-check. Name the function every write path calls versus the one decode calls. State what
     `decodeSql` does on a type error.
   - Required: say why `rowCap`/`maxResponseBytes` differ from `pagination`/`rateLimit`, which are range-validated at decode
     today.
   - Required: add a red test where a stored 25,001 decodes `Right` and the run fails naming the source and the ceiling.
     Add the matching mutation (validator moved into decode → that test goes red).

2. **The "update" write path does not exist, and the gap matters for the motivating case.** The `source-read-limits` spec
   ("source create and update") and R3 assume a source config update. `UpdateDataSourceRequest` carries only `name`
   (`DataSourceProtocol.scala:164`; `DataSourceService.update` `:599-624`).
   - As planned, `rowCap`/`maxResponseBytes` can only be set at create time. Raising the cap on an existing source, such as
     the Sleeper dictionary, means deleting and recreating it, and delete returns 409 while any pipeline references the
     source (HEL-989).
   - Required: remove the update path from the spec and R3.
   - Required: record explicitly in the proposal Non-goals and in the design that the limits are create-time only, and
     state the consequence for referenced sources. The orchestrator can then decide whether the owner must rule on a
     config-patch route, which would be a scope expansion. Do not leave it implicit.

3. **The D5 permit does not cover the peak D4 sizes it from.** The permit is released "after the parse" inside the issuer.
   Full row materialization (`toRowsEither` before `.take`, `RestApiConnectorDriver.scala:273-276`) and engine row mapping
   (`InProcessPipelineEngine.scala:836-838`) both happen after the release, yet D4's peak includes them. Concurrent
   post-permit tails are therefore unbounded by the pool.
   - Required: either hold the permit until the read's rows are produced, which means it is acquired at the read level,
     not inside `issueOutcome`; or measure the in-permit and post-release retained heap separately and size both.
   - Required: specify behaviour across HEL-597 retries (`RestRetry.issue`) and across pages: is it one permit per page or
     per read? What bounds the retained heap of a paged read at the raised limit, up to `maxRequests` 100 ×
     `maxResponseBytes`?

4. **The D4 measurement is not a worst case.** The whole body is parsed, and all its rows are materialized, before the row
   cap applies. So the peak for a body at the ceiling depends on how many JSON nodes it holds, not on `rowCap`. S1
   (~12.9k fat rows) and S2 (25k flat rows) both stay at or under 25k rows.
   - Required: add S5, a 16 MiB document at maximal node density (hundreds of thousands of tiny objects or short numeric
     values, far more than 25k rows), plus the same shape at 8 MiB as today's baseline.
   - Required: add a paged shape at the raised limit if permits are per page (see 3).
   - Required: name the sample points so that the bytes, the decoded String, the AST and the rows are measured at the
     moment they all exist together. RunPathHeapSpec's boundary-after-GC sampling cannot see inside
     `entity.data.utf8String.parseJson`, so the spec needs a seam or must hold the references explicitly.
   - Required: define S4's value widths. Also state that SQL per-value width is unbounded today (`setMaxRows` only;
     `rs.getString`), so S4 measures a declared representative shape, not a worst case, and that this exposure is
     multiplied by 25 at the ceiling.
   - Required: extend the decision rule to S5. If it exceeds 192 MB, stop and report the number together with the 8 MiB
     baseline.

5. **helio-mcp and assistant forwarding sites can silently drop the new fields.** D9 says only that the "input schemas
   accept both fields". The forwarding code projects fields by name: the `pipelinesHandlers.ts:103-113` sql inline root,
   `helioApi/sources.ts:254-270` `createSqlDataSource`, and the REST create forwarding in `helioApi.ts`. A schema that
   accepts `rowCap` while a forwarder drops it would ship a silent drop, which is exactly what the spec forbids.
   - Required: enumerate every MCP forwarding site (REST and SQL; standalone create, inline root and proposal).
   - Required: test that a `rowCap`/`maxResponseBytes` given to the MCP tool reaches the backend request body.
   - Required: decide explicitly whether the in-app assistant proposal tool description (`AssistantProposalToolSchemas.scala:206`,
     which HEL-597 updated for `rateLimit`) and the verified-config equality check (`AssistantToolExecutor.scala:240`)
     carry the new fields, and record the decision.

### Non-blocking notes

- D8's file list leaves out `PipelineProposalService.scala` (711 lines) and `AssistantProposalToolSchemas.scala` (655 lines),
  both of which the change touches. C3 covers them, but list them in the before/after table.
- D6 should name `issueTest`/`RestResponseReads.countWithinLimit` (the test path counts against `maxStrictBytes`) and
  `RestRetry.issue` as plumbing sites, so the test route honours the per-source limit.
- `SqlSourceConfigPayload` has two `jsonFormat7` instances (`DataSourceProtocol.scala:661`, `DataSourceConfigCodec.scala:19`).
  Both must change; the compiler enforces it.
- D7's legacy default reads `SourceReadLimits.DefaultRowCap`. If the default ever changes, pre-change records would be
  misattributed. Acceptable, but say so in the parser comment.
- Persisted and live `TruncatedRead` are built in two places: `PipelineRunSupport.scala:55` (primary) and
  `InProcessPipelineEngine.scala:878` (secondaries). Because `SourceReadStats` gains `rowCap`, both are covered. Make sure
  M3/M4 exercise a secondary read as well as the primary.
