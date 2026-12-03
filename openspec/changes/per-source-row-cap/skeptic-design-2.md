## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `aa05383c4e199e9897f770e60bce6a84a6a831d1`. The change dir is untracked, so the artifacts were read from
the working tree. Owner rulings 1-4 (2026-12-02) are binding and were not reopened.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=feature/per-source-row-cap/HEL-1012`.
- Round-1 CR1 (decode boundary). The codec does route through the write validators today:
  `DataSourceConfigCodec.decodeRest` calls `RestApiConfigPayload.toDomain` (`DataSourceConfigCodec.scala:65`) and
  `decodeSql` calls `SqlSourceConfigPayload.toDomain` inside a `DeserializationException` catch that falls back to a
  degenerate config (`:82-88`). D1/D2/D3 now split parsing (type only, used by decode) from range checks (used by writes
  and at read time through `SourceReadLimits.rowCap`/`bodyLimit`). They state the reason the limits differ from
  `pagination`/`rateLimit`, describe SQL type-error handling through the existing catch, and add R3b and M9. That design
  matches the repo's own "decode-is-total" precedent (`model.scala:313-317`, `rejectBodyOnSafeMethod` is checked at the
  request choke points and never at decode). **Resolved.** There is one small naming gap, noted below.
- Round-1 CR2 (no update route). `UpdateDataSourceRequest(name: Option[String])` is at `DataSourceProtocol.scala:164`.
  The update path has been removed from the spec (the "out-of-range" requirement now says there is no route that
  changes limits). Create-time-only is recorded in the proposal Non-goals and in D2, with the HEL-989 consequence and a
  follow-up. I judge this sound: the motivating Sleeper case is a lookup secondary, so a new source can be repointed
  through the step config. **Resolved.**
- Round-1 CR3 (permit scope). D5 now acquires at the read level, holds the permit across pages and `RestRetry` retries,
  and releases once. M11 and the spec requirement "until its rows have been produced" are added. **This holds for the
  run fetch (`RestApiConnectorDriver.scala:264-279`, where `take` happens inside the driver). It does not hold for
  preview**, which D5 lists as an entry point. See CR1 below.
- Round-1 CR4 (measurement worst case). S5 at 16 MiB and 8 MiB was added, along with S7 (paged at the raised limit),
  explicit held references at the sample moment, S4's widths, the statement that SQL value width is unbounded, and a
  decision rule over `max(S1,S2,S5@16,S7)` that stops and reports above 192 MB. **Resolved.**
- Round-1 CR5 (MCP forwarding). D9 now requires every by-name forwarder to pass both fields through, with a test per
  site, plus R7 and M10. The assistant decision is recorded: carry both fields in `AssistantProposalToolSchemas` and in
  the verified-config equality (`AssistantToolExecutor.scala:238-245` compares the whole payload, so it picks up the
  new fields). Proposal tools pass `config` through as `z.record` (`pipelineProposal.ts:66,81,93`), so nothing is
  dropped there. **Resolved.** One site is not named, see the notes.
- Write-path enumeration in D2, checked by grep: `SourceService:84,131,156,319,342,365,379`, `RestEphemeral:14`,
  `PipelineProposalAnalyze:271,318`, `PipelineProposalService:310,683`, `ProposalRateLimit:10`. All are covered. Proposal
  REST configs never reach `toDomain` (only `validatePagination`/`validateRateLimit`), so the "`ProposalRestApiConfig` /
  `ProposalRateLimit` carry-over" item in D2 is necessary, and it is listed.
- `MaxRunRows` readers outside the engine: `PipelineRunQueries:215`, `PipelineRunSupport:63`,
  `CreateSourceEnvelope:80-93`, and a doc at `DataSourceProtocol:248`. These match the D1/D7 repoint list.
  `SourceSampleService.SampleMax = 1000` (`:164`) predates this change, and D7 keeps it.
- D8 line counts match `wc -l` (1015/1003/833/529/452/711). `RestApiConnectorDriver.scala` is at 373 and will receive
  the permit code, so C3 (stay under ~400) binds it.

### Verdict: REFUTE

Four of the five round-1 items are genuinely resolved. CR3 is resolved for the run path only. One concrete hole remains,
and it defeats the permit's purpose on a user-triggered route.

### Change Requests

1. **D5's permit does not cover the preview read's peak, and the entry-point list is incomplete.**
   - `SourceService.previewRest` (`SourceService.scala:470-485`) calls the raw
     `RestApiConnectorDriver.fetch(config, ctx): Future[Either[String, JsValue]]` (`RestApiConnectorDriver.scala:152`).
     That call returns the whole parsed body. The caller then runs `toRowsEither` over the full AST outside the driver.
   - D5 releases the permit "when the driver's result (rows after `take`) is produced". For this overload, the driver's
     result is the entire AST, with no `take`. So a preview of a 16 MiB opt-in source holds the AST and materializes
     every row after release. That is the unbounded post-permit tail round-1 CR3 named.
   - Preview is user-triggered: 30 per minute per user under the source-fetch limiter, with concurrency 80. Several
     concurrent previews of node-dense bodies (S5) can therefore stack outside the pool. D4's post-release sample
     measures only the run residue.
   - Required: state that preview's rows (after `toRowsEither(...).take(10)`) are produced inside the permit. Either
     move preview onto a driver method that returns the head rows, or have preview acquire and release around its own
     row extraction. Add a preview case to R6/M11.
   - Required: list every public driver entry point D5 governs, and for each say whether it takes a permit and where the
     permit is released:
     - `fetch(config, ctx)` (`:152`, the preview path)
     - `fetch(config, maxRows, ...)` (`:264`, run, sample and draft preview through the engine)
     - `inferSchema` (`:207`)
     - `inferSchemaForConnector` (`:233`) and `inferSchemaForResolvedConnector` (`:248`), used by
       `SourceService.scala:238-239` (these are not named today; "infer" is ambiguous between them)
     - `fetchEphemeral` (`:328`) and `inferSchemaEphemeral` (`:358`)
     - `testConnection` (`:187`) and `testConnectionEphemeral` (`:352`)
   - For the two test entry points, note that `RestResponseReads.countWithinLimit` (`RestResponseReads.scala:34-48`)
     counts bytes and never holds the body. A permit there costs a slot without bounding any heap. Decide explicitly
     whether test is exempt from the pool.

### Non-blocking notes

- D2/D3 name the SQL write function (`toDomainChecked`) and the SQL decode function (existing `toDomain`, parse only).
  For REST they name only the write function (`toDomain`). Name the REST stored-decode variant too, for example
  `toDomainStored`: `toDomain` minus the limit range checks, still validating `pagination`/`rateLimit` and the
  connector id. That stops `decodeRest` from accidentally dropping the existing pagination/rateLimit validation.
- D9's grep heuristic ("every place `rateLimit` is forwarded") cannot find SQL forwarders, because SQL has no
  `rateLimit`. Name the standalone SQL tool explicitly: `helio-mcp/src/tools/writePipelineSteps.ts:33` (zod schema) and
  `:42-44` (destructures by name into `api.createSqlDataSource`). The R7 SQL scenario only catches it if the test drives
  the tool handler, not `helioApi` directly.
- The large-read pool claims its own 25% heap share (192 MB) alongside `RunLimits`' per-run 192 MB and draft preview's
  192 MB. A permit holder is usually also a run. In `measurements.md`, state how the shares combine at worst case, or
  why they do not stack.
- `SourceSampleService.SampleMax`'s doc comment ("Equal to the engine's run cap") must change, as D7 already says.
  `SampleMax` remains a pre-existing `1000` literal, and the grep proof must explain it rather than flag it.
