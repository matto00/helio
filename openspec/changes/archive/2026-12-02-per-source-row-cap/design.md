# Design: per-source row cap and REST body limit (HEL-1012)

## Context

- `InProcessPipelineEngine.MaxRunRows = 1000` (engine companion, line 117) bounds only `rest_api` (`connector.fetch(r.config,
  maxRunRows, ...)`) and `sql` (`SqlConnectorDriver.fetchPooled(s, maxRunRows, ...)`) reads. Other kinds are uncapped.
  Readers: the engine, `PipelineRunSupport:63` and `PipelineRunQueries:215` (`composeTruncationNotice(reads, MaxRunRows)`),
  `CreateSourceEnvelope:86-93` (`rowCapNotice`), `DataSourceProtocol` docs, and specs.
- The REST 2xx body is read whole by `RestRequestIssuer.issueOutcome` with `toStrict(timeout,
  RestResponseReads.maxStrictBytes(system))` (8 MiB, HEL-1877), then `utf8String.parseJson`. Every REST read (run, create,
  infer, test, preview, sample, each page) goes through it.
- HEL-1660 `RunLimits` bounds the walk after the fetch (100k rows/node, 2.6M live cells, 3.9M post-walk cells; sized to
  <=192 MB = 25% of the 768 MB prod heap). It does not see the connector's own body bytes and JSON AST.
- Persisted truncation lives in `pipeline_runs.truncated_reads` JSONB (V104); `parseTruncationRecord` rebuilds
  `TruncatedRead` and the notice from it. No migration is needed to add a key.
- Precedent: HEL-597 (`openspec/changes/archive/2026-12-02-rest-rate-limit-backoff/`) added an optional REST config
  object (`rateLimit`) through exactly the surfaces this change touches: payload parse + validate, `RestEphemeral`,
  `ProposalRestApiConfig`, `PipelineProposalAnalyze/Service`, `schemas/sources/data-source.schema.json`,
  `create-pipeline-request`/`pipeline-proposal` schemas, helio-mcp `restDataSourceSchema.ts`/`write.ts`/
  `pipelinesHandlers.ts`/`apiTypes`. Follow it surface for surface.

Owner rulings 2026-12-02 (escalation answered, recorded): (1) option A, a per-source `rowCap` on `rest_api` and `sql`
checked against one code ceiling next to the default; 400 over it, never clamp; absent = exactly 1000. (2) ceiling
25,000. (3) no virtualization gate. (4) fold in the REST body limit, bounded per source with a hard code ceiling, 400 over
it, no global raise, measured worst-case heap; if a safe ceiling cannot cover ~15 MB, escalate with the number.

## Goals / Non-Goals

Goals: the six ticket ACs; the 14.6 MB single-document case readable when (and only when) a source opts in; truncation
reporting against the effective cap, live and persisted.

Non-goals: source-form UI fields; changing uncapped kinds, `SourceSampleService.SampleMax`, draft-preview limits,
payload-history caps, the HEL-1133 write-back cap; tier gating; operator env vars for either ceiling.

## Decisions

### D1. One home for every read limit: `SourceReadLimits`

New `backend/src/main/scala/com/helio/domain/engine/SourceReadLimits.scala` (object). It holds:

- `DefaultRowCap: Int = 1000` (MOVED from `InProcessPipelineEngine.MaxRunRows`; the old name is deleted and every reader
  repointed, so there is still exactly one definition),
- `RowCapCeiling: Int = 25000`,
- `MaxResponseBytesCeiling: Long` (value fixed by D4's measurement),
- `LargeReadPermits: Int` (value fixed by D4's measurement),
- `rowCap(ds: DataSource): Either[String, Int]` -- the effective cap for a REST/SQL source: its `rowCap` or
  `DefaultRowCap`; `Left` naming the source and the ceiling when a stored value is out of range (D3),
- `bodyLimit(config: RestApiConfig, systemDefault: Long): Either[String, Long]` -- the source's `maxResponseBytes` or
  `systemDefault`; `Left` when a stored value is out of range,
- the validators, split: type-only parsers (`parseRowCap(JsValue)`, `parseMaxResponseBytes(JsValue)`) used by both
  write and stored decode, and range checks (`checkRowCapRange`, `checkMaxResponseBytesRange`) used by writes and by the
  read-time `rowCap`/`bodyLimit` above. `Left` messages name the field and the range, e.g.
  `rowCap must be an integer from 1 to 25000`.

Moving the constant out shrinks the engine file (D8). The engine's private `maxRunRows` val is removed; `loadRowsWithStats`
calls `SourceReadLimits.rowCap(ds)` and fails the read (`Future.failed(IllegalArgumentException)`) on `Left`.

### D2. Config shape and the write paths (create-time only)

- Domain: `RestApiConfig.rowCap: Option[Int] = None`, `RestApiConfig.maxResponseBytes: Option[Long] = None`,
  `SqlSourceConfig.rowCap: Option[Int] = None`.
- Wire payloads carry the raw value as `Option[JsValue]` (the HEL-1013/HEL-597 pattern), so a string, float, or
  out-of-range value is a `400` with our message rather than a spray deserialization error or a silent drop. `fromDomain`
  echoes the values back (omitted when `None`). Neither is a secret. Both `SqlSourceConfigPayload` JSON formats
  (`DataSourceProtocol` and `DataSourceConfigCodec`, `jsonFormat7` -> 8) and the REST ones change.
- Validators are split in two (D1): `parse*` = type only (an integer JSON number that fits the type), `check*Range` =
  range. The WRITE functions are `RestApiConfigPayload.toDomain` / `validateTuning` (infer, test) and a new
  `SqlSourceConfigPayload.toDomainChecked: Either[String, SqlSourceConfig]`; each runs parse AND range. The STORED-DECODE
  functions, used only by `DataSourceConfigCodec` (D3), run parse only: for REST a new `RestApiConfigPayload.toDomainStored`
  (exactly `toDomain` minus the two limit range checks -- it still validates `pagination`, `rateLimit`, `auth` and the
  connector id, so `decodeRest` loses none of today's validation); for SQL the existing `SqlSourceConfigPayload.toDomain`
  (type-parse only, total, inside `decodeSql`'s existing `DeserializationException` catch).
- Limits are CREATE-TIME ONLY. There is no source config update route: `UpdateDataSourceRequest` carries only `name`
  (`DataSourceService.update` copies only `name`). So raising the cap of an existing source means creating a new source;
  a source referenced by a pipeline cannot be deleted (409, HEL-989), so the old one stays until its pipelines are
  repointed. Recorded as a non-goal; a config-patch route is a separate follow-up (raised through follow-up triage at
  Delivery, not built here).
- Write paths that MUST reject out-of-range values with `400` and write nothing (skeptic-design-1 enumeration, to be
  re-verified by grep and listed in `files-modified.md`): `SourceService` `:84,:131,:156,:319,:342,:365,:379`;
  `PipelineRootWrites` (inline roots via `sourceService.createSql/createRest`); `PipelineRootDryRun`
  (`dryRunSqlSchema`/`dryRunRestSchema`); `PipelineProposalAnalyze` `:271,:318`; `PipelineProposalService`
  `:160,:310,:323,:477,:682`; `ProposalRestApiConfig` / `ProposalRateLimit` carry-over; `RestEphemeral:14`;
  `AssistantToolExecutor` `:202,:240`.
- Assistant (in-app proposal tool): CARRY both fields, as HEL-597 did for `rateLimit` -- add them to the REST (and SQL)
  config keys in `AssistantProposalToolSchemas` and include them in `AssistantToolExecutor`'s verified-config equality, so
  an agent-built lookup source (the motivating case) can opt in and a proposal cannot silently differ from what was
  verified.

### D3. Stored values: type-checked at decode, range-checked at use

`DataSourceConfigCodec.decodeRest/decodeSql` call the stored-decode function (type-parse only), never the range check,
so a stored `rowCap: 25001` decodes `Right` with `rowCap = Some(25001)`. `SourceReadLimits.rowCap(ds)` / `bodyLimit`
then return `Left`, and every read of that source fails with an error naming the source and the ceiling. Never clamp.

Why these differ from `pagination`/`rateLimit`, which `toDomain` validates fully at decode: those have fixed shapes whose
validity cannot change after write, so a stored invalid value is genuinely malformed. A limit's validity depends on a
ceiling constant that may be lowered later; the spec requires that case to fail loudly naming the ceiling, which the
`__malformed__` sentinel (`DataSourceRepository.rowToDomain`) cannot do.

A stored limit of the wrong JSON TYPE (impossible through the API) is malformed: REST takes the existing `Left` ->
sentinel path; SQL keeps `decodeSql`'s existing degenerate-config fallback for a `DeserializationException` (the stored
decode raises one for a type error, so no new branch is needed). The executor must confirm this by test.

### D4. Measure first; the body ceiling and permit count come from the measurement

The whole 2xx body is parsed and all its rows materialized before the row cap applies
(`RestApiConnectorDriver.scala:273-276`), so the peak of a read depends on the body's JSON node count, not on `rowCap`.
Before any implementation, add `LargeReadHeapSpec`. It must hold explicit references so the body bytes, the decoded
String, the parsed AST and the materialized rows are all live at the sampling moment (a boundary-after-GC sample like
`RunPathHeapSpec` cannot see inside `utf8String.parseJson`); sample after a double GC with those references held, then
again after the permit would be released (D5), holding only what the read returns. Shapes:

- S1: 16 MiB single document of Sleeper-shaped objects (~1.3 KB, nested), rowCap 25,000.
- S2: 16 MiB of 25,000 flat objects.
- S5: 16 MiB at maximal node density (an array of hundreds of thousands of tiny objects / short numbers), and the same
  shape at 8 MiB as TODAY's baseline (which ships unpermitted now).
- S3: a paged read reaching 25,000 rows at the default 8 MiB per page; S7: a paged read at the raised limit (pages at
  16 MiB, accumulated rows up to 25,000).
- S4: SQL read of 25,000 rows x 10 columns, each value a 20-character string. SQL per-value width is unbounded today
  (`setMaxRows` only, `rs.getString`), so S4 measures a declared representative shape, not a worst case; that exposure
  is 25x larger at the ceiling. Record this in `measurements.md`.

Record method and numbers in `openspec/changes/per-source-row-cap/measurements.md`, including how the large-read pool's
192 MB share combines with `RunLimits`' per-run 192 MB and the draft preview's 192 MB at worst case (a permit holder is
usually also a run: the in-permit peak happens during the source fetch, before the run's walk holds frames, so state
whether the two peaks can coincide and, if they can, size the permit count against what remains). Candidate
`MaxResponseBytesCeiling` = 16 MiB (covers 14.6 MB = 13.9 MiB). Decision rule, with `inPermit = max(S1,S2,S5@16,S7)`:

- `inPermit` <= 192 MB: ceiling = 16 MiB, `LargeReadPermits = max(1, min(4, floor(192 MB / inPermit)))`.
- otherwise: STOP and report the numbers (with the S5@8 MiB baseline) to the orchestrator, which escalates to the owner.
- If S3 or S4 (the row ceiling at the default body limit) peaks above 192 MB, also stop and report.
- The post-permit residue (rows returned after `take`, at most `rowCap`) is retained by the run and must be within what
  `RunLimits` prices for the source frame; the executor confirms the source frame is counted by the run's live-cell budget
  and states it.

### D5. Large-read permit: one per read, held until the rows exist

A per-instance permit pool (new small class, e.g. `domain/connectors/LargeReadGate.scala`) with `LargeReadPermits`
permits, used through one combinator, `LargeReadGate.withPermit(effectiveLimit)(read: => Future[A]): Future[A]`. It is a
no-op when the limit is at or below the system default. Otherwise it acquires a permit (waiting at most 30 seconds, then
failing with `Server busy with other large REST reads; try again shortly`), runs `read`, and releases exactly once when
the returned future completes (success, failure, timeout, stream error). Acquisition is a `Future`; no thread is parked
in an actor path.

The rule: `withPermit` wraps the OUTERMOST scope in which the read's bytes, AST and full row set exist, so the permit is
held across every page and every HEL-597 retry (`RestRetry.issue`) and until the bounded result (rows after `take`, a
schema, or head rows) has been produced. Exactly one `withPermit` per read; the raw issuer and paging layers never
acquire, so nothing nests (no deadlock on a pool of one). Entry points (`RestApiConnectorDriver`, line numbers as of
`aa05383c4`):

| Entry point | Used by | Permit | Released after |
| --- | --- | --- | --- |
| `fetch(config, maxRows, ...)` `:264` | engine: runs, sample, saved preview | inside the driver | rows after `take` |
| `fetch(config, ctx)` `:152` (raw AST) | `SourceService.previewRest` `:470-485` | REPLACED: preview moves to a new driver method `fetchHead(config, n, ctx)` that wraps fetch + `toRowsEither` + `take(n)` in `withPermit`; the raw overload is kept only if another caller needs it, and then that caller wraps its own row extraction | head rows |
| `inferSchema` `:207`, `inferSchemaForConnector` `:233`, `inferSchemaForResolvedConnector` `:248`, `inferSchemaEphemeral` `:358` | create, infer, inline roots, dry runs (`SourceService:238-239` etc.) | inside each driver method | the inference result (schema, observed count) |
| `fetchEphemeral` `:328` | its callers (executor enumerates) | each caller wraps fetch + its row extraction, as for preview; or the method is changed to return bounded rows inside the permit | the caller's bounded result |
| `testConnection` `:187`, `testConnectionEphemeral` `:352` | test route | EXEMPT: `RestResponseReads.countWithinLimit` counts bytes and never holds the body, so a permit would cost a slot and bound nothing; test still honours the per-source byte limit (D6) | n/a |

R6/M11 cover the run path AND preview (preview of an opt-in source with all permits held fails with the busy error; M11
variant: preview extracts rows after release -> red via an instrumented gate that records acquire/release order).
A paged read at the raised limit retains at most one page's bytes+AST plus the accumulated rows (bounded by `rowCap` + one
page), measured as S7.

### D6. Body limit plumbing

`RestRequestIssuer.issueOutcome` takes the effective limit instead of reading `maxStrictBytes(system)` directly; the paged
fetch passes it for every page; `RestRetry.issue` forwards it; the test path (`issueTest` /
`RestResponseReads.countWithinLimit`, which counts against `maxStrictBytes`) uses it; the ephemeral (infer/test/preview)
path passes the payload's validated limit. The curated oversize error and the egress guard (HEL-879, HEL-1013
same-origin) are unchanged; existing failure-message specs must still pass untouched.

### D7. Truncation reporting carries the cap

- `SourceReadStats` and `TruncatedRead` gain `rowCap: Int`; the engine's `makeContext` records it per read.
- `composeTruncationNotice(reads)` drops its `cap` parameter and each clause interpolates `r.rowCap`. Wording at 1000 is
  byte-identical to today (existing notice tests in backend, frontend and helio-mcp stay green unedited -- if one needs
  editing, that is a defect symptom).
- Wire `TruncatedReadResponse.rowCap: Int` (always present on responses). Persisted JSONB entries gain `rowCap`;
  `PipelineRunQueries.parseTruncationRecord` defaults a missing key to `SourceReadLimits.DefaultRowCap` (correct: every
  pre-change cap was the default) and recomposes the notice from per-read caps.
- `TruncatedRead` is built in two places (`PipelineRunSupport` primary, engine `makeContext` secondaries); both carry the
  cap. `parseTruncationRecord`'s comment states that the legacy default is the pre-change cap, so a future default change
  must not reuse it for old records.
- `CreateSourceEnvelope.rowCapNotice` compares the inferred total against the created config's effective cap and names it.
- `SourceSampleService` keeps `SampleMax` as its own constant; its doc comment stops claiming equality with the run cap. It
  reads through the engine at the source's effective cap and returns at most `SampleMax` rows.

### D8. File size (fix-in-PR)

Already-over-limit files this change touches -- `InProcessPipelineEngine.scala` (1015), `model.scala` (1003),
`DataSourceProtocol.scala` (833), `SourceService.scala` (529), `PipelineProtocol.scala` (452),
`PipelineProposalService.scala` (711), `AssistantProposalToolSchemas.scala` (655) -- must end no longer than
they started. Make room by behaviour-preserving moves into new files, e.g. `RestApiConfig`/`SqlSourceConfig` (+ companions)
from `model.scala` to `domain/model/SourceConfigs.scala`; the REST/SQL config payloads (+ companions) from
`DataSourceProtocol.scala` to `api/protocols/sources/SourceConfigPayloads.scala`. Files under 400 lines must stay under
~400; new files under 400. Record before/after `wc -l` in `files-modified.md`.

### D9. Contracts and seam

- `schemas/sources/data-source.schema.json` (REST and SQL config: `rowCap` 1..25000, REST `maxResponseBytes`
  1..ceiling), `schemas/pipelines/create-pipeline-request.schema.json`, `schemas/pipelines/pipeline-proposal.schema.json`,
  and `TruncatedReadResponse` (`rowCap`, required) in `schemas/pipelines/pipeline-run-record.schema.json` and wherever the
  run-result schema defines it. Same PR.
- helio-mcp: input schemas accept both fields with the same bounds, AND every forwarder that projects config fields by
  name passes them through: `pipelinesHandlers.ts` (inline REST and SQL roots, ~`:103-113`), `helioApi/sources.ts`
  `createSqlDataSource` (~`:254-270`), the standalone SQL tool `tools/writePipelineSteps.ts` (zod schema ~`:33`,
  by-name destructure into `api.createSqlDataSource` ~`:42-44`), the REST create forwarding in `helioApi.ts`, and the
  proposal forwarding (proposal tools pass `config` as `z.record`, verify nothing strips it). SQL has no `rateLimit`, so
  SQL forwarders are found by grepping `createSqlDataSource`/`dialect`, not `rateLimit`. Forwarding tests drive the TOOL
  HANDLER (not `helioApi` directly) so a by-name destructure in the handler is caught. The
  executor enumerates every site by grep (`rateLimit` is the precedent field: every place it is forwarded must also
  forward `rowCap`/`maxResponseBytes`) and adds a helio-mcp test per site asserting both values reach the backend
  request body. Run-record types carry `rowCap`.
- Seam test: a backend spec drives the real routes (source create with `rowCap`, a run truncated at it, run-history
  read) and writes/asserts a shared fixture under `shared-test-fixtures/`; a helio-mcp test reads that same fixture
  through its types/relay (pattern `AskSeamSpec`, `restRateLimitSeam.test.ts`). Frontend: update types only if the
  schema-drift check requires it.
- CLAUDE.md: update the REST pagination / source bullets and add `rowCap`/`maxResponseBytes` to the API contract text.

### D10. Red first, mutations

Red tests committed (as `.txt` evidence) before implementation:

- R1 (the AC test): a run over a local REST fixture of 1,500 rows with `rowCap: 2000` returns 1,500 rows, no truncation.
  Also a paged variant past 1,000 rows, and a SQL variant on the lane DB.
- R2: no override, 1,001-row fixture -> exactly 1,000 rows, truncated, `rowCap: 1000`.
- R3: `rowCap` 0, 25,001, `"2000"`, 2000.5 (and `maxResponseBytes` 0 / ceiling+1) -> `400` naming the field, at each
  D2 write path (source create REST+SQL, infer/test, inline pipeline root, root dry run, proposal analyze/apply, assistant
  tool).
- R3b: a stored config with `rowCap: 25001` (written to the repository directly) decodes `Right`, the source still lists,
  and a run over it fails naming the source and 25,000. A stored SQL config with `rowCap: "x"` takes the degenerate path.
- R7: helio-mcp forwarding tests (D9).
- R4: overridden truncation -> live and persisted `truncatedReads[].rowCap` = override; notice names it; legacy persisted
  entry -> 1000.
- R5: 9 MiB body: default source fails with the existing error; source with `maxResponseBytes` 10 MiB reads it.
- R6: permit pool -- with permits held, a large read fails with the busy error after the wait; a default read proceeds.

Mutations (each must turn a named test red; record in `evidence/mutation-M*.txt`): M1 engine ignores `rowCap` (reads
default) -> R1 red; M2 validator clamps instead of rejecting -> R3 red; M3 persisted `rowCap` dropped -> R4 red; M4
notice uses default cap -> R4 red; M5 issuer ignores per-source body limit -> R5 red; M6 permit not acquired -> R6 red;
M7 legacy default removed -> R4 legacy red; M8 a write path skips validation -> R3 red for that path; M9 range check
moved into stored decode -> R3b red; M10 an MCP forwarder drops the field -> R7 red; M11 permit released before rows are
produced / not held across pages -> R6 red. M3/M4 must be shown on a truncated SECONDARY read as well as the primary.

Grep proof: `grep -rnw 1000 backend/src/main/scala` shows no new row-cap literal; only `SourceReadLimits.DefaultRowCap`
plus the pre-existing, separately-owned constants (`SourceSampleService.SampleMax`, `DraftPreviewLimits.MaxResponseRows`,
`PayloadHistoryConfig.DefaultMaxRows`, `WindowStep.MaxFrameSize`, storage `pageSize`, `getNotifications(1000)`), each
explained in the evidence file.

## Risks / Trade-offs

- A 25,000-row Output snapshot is up to ~5 MB JSONB for flat rows and more for wide ones; history payloads remain capped
  separately (`PAYLOAD_HISTORY_MAX_ROWS`). Accepted by the owner's ceiling ruling.
- `SourceSampleService` may now read up to the source's cap to return 1,000 rows; it is rate limited by the source-fetch
  limiter and the large-read pool.
- A lowered ceiling later fails existing sources loudly rather than silently changing results (deliberate).

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script it invokes is touched.

## Implementation notes from the design gate (skeptic-design-3, non-blocking)

- `fetchEphemeral` has no production caller (tests via `fetchOverride` only). Do not wrap both it and
  `inferSchemaEphemeral` in permits (exactly one permit per read; nesting deadlocks a pool of one).
- The SQL stored type-parse must raise `DeserializationException` specifically so a wrong-typed stored value takes
  `decodeSql`'s degenerate path; R3b proves it.
- `EphemeralRestConfig` must carry the validated `maxResponseBytes` from `RestEphemeral:14`.

## D11. JSON value-count budget for opt-in bodies (owner ruling 2026-12-02, after D4 stopped)

D4's measurement (`measurements.md`) showed heap tracks the number of JSON values, not bytes: a 16 MiB body peaked at
82 MB for Sleeper-shaped JSON but 429-649 MB for maximally dense JSON (and 217-327 MB at today's 8 MiB default). Owner
ruling (option a):

- For a source whose effective body limit exceeds the system default (opt-in only), the read runs a bounded,
  streaming pre-parse scan over the received body bytes that counts JSON values (scalars, objects, arrays) WITHOUT
  building an AST or decoding a String, stopping as soon as the count passes `MaxJsonValues`. Over the budget, the read
  fails with a curated error naming the source, the budget, and that the response has too many JSON values (never a
  silent truncation). Scan memory is O(1) beyond the already-held bytes (nesting depth tracked by a counter only).
- `MaxJsonValues` is a code constant in `SourceReadLimits`, chosen from re-measurement so that the worst opt-in case
  (S5a/S5b shapes at the budget, S1, S2, S7) is within 192 MB in-permit; it must still admit the Sleeper-shaped 16 MiB
  document (S1). Record value counts per shape in `measurements.md`. If no budget satisfies both, stop and report.
- Default-limit (non-opt-in) reads are unchanged: no scan, no new failure mode. The pre-existing 8 MiB dense exposure is
  a follow-up (raised through triage by the orchestrator), not folded in.
- Placement: inside the D5 permit, between `toStrict` and `parseJson`, for every page and every entry point that takes a
  permit. The scan's own heap is measured (it should be ~0).
- Retained-heap probe (owner item 2): before relying on the post-release numbers, determine whether the 400-630 MB held
  after a dense read with 25k rows kept is a real retention defect in production code or an artefact of the spec (a
  reference still held, GC timing). Record the probe and its conclusion in `measurements.md`. Fix inline only if the
  defect is in code this change already modifies AND the fix is needed for an honest D11 measurement; otherwise report it
  with evidence for follow-up triage.
- Red tests: R8 an opt-in body over the value budget fails with the curated error; a Sleeper-shaped 16 MiB body passes;
  a default-limit dense body (under 8 MiB) is unaffected. Mutation M12: scan skipped -> R8 red. M13: scan applied to
  default-limit reads -> the default-unaffected test red.
