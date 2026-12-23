## Context

- REST schema inference (`RestApiConnectorDriver.inferSchema` — the `ConnectorDriver` trait override — `inferSchemaForConnector`,
  `inferSchemaForResolvedConnector`, `inferSchemaEphemeral`) fetches page one, extracts rows (`RestRootSelector.read`), and calls
  `SchemaInferenceEngine.inferSchemaFromRows` → `inferFromObjects` → `JsonFlattener.detectMapPaths` (the HEL-2205/HEL-2212 counting
  pass) → `fieldsOver` (the column list).
- A default-limit read (≤ 8 MiB) holds a per-principal slot, a body reservation and a parse reservation
  (`ReadReservations`, `DefaultReadPools`: 256 MB body, 384 MB parse); an opt-in read (raised `maxResponseBytes`, up to
  16 MiB) holds the single large-read permit and is bounded at `MaxJsonValues = 750,000` values
  (`RestRequestIssuer.scala:176`). All of these are released when the read's future completes (`withReads` → `finish`),
  before the route marshals the `InferredSchema` and before the bytes are written to the client.
- The per-instance source rows pool (`SourceRowsPool.shared`, 352 MB, HEL-1987) is the shared budget for the rows engine
  loads keep. SQL infer claims from it through a unit the SQL driver opens and closes itself when its read ends
  (`SqlRowsClaim`). REST inference does not claim from it. Taking the rows claim before the slot/body/parse acquisitions is
  the order HEL-1987 already uses (`RestApiConnectorDriver.scala:276`).
- The 1,536 MB heap model already shares out about 1,440 MB (256 MB other live data, 384 parse, 256 body, 352 rows, about
  192 for the large-read permit): there is no room for a new pool.
- HEL-2205's measurements (1,536 MB heap, 256 MB other live data, 4 CPUs): flat 930,000 fields 8 MiB OOM 1/3 and 2/4;
  nested 100,000 fields 900 KB OOM 8/16; nested 197,000 fields 1.8 MB OOM 2/4.
- The real Sleeper player dictionary (`GET https://api.sleeper.app/v1/players/nfl`, fetched 2026-12-21, 14,665,388 bytes,
  `.concertino/scratch/HEL-2215/sleeper-players-nfl.json` in the main checkout): 656,710 columns, 10,721,855 column-name
  characters, 691,030 JSON values, 21,764 parent-only names (HEL-2205's 10,848,794 counts parent-only names and charges
  top-level names 0). Sleeper is bound first by the opt-in value budget (691,030 of 750,000).
- Measured at planning on Sleeper (retained sizes, 4 × `System.gc`, a lower bound of the peak; probes 6–9, raw output and
  source persisted under `.concertino/runs/HEL-2215/evidence/.concertino/scratch/HEL-2215/probe{6,7,8,9}-*` in the main
  checkout). TODAY's infer response alone holds 413.4 MiB (`InferredSchema` 110.2, `toSchemaFields` 18.0, response objects
  23.0, spray AST 138.2, String 62.0, bytes 62.0): over the pool, hence the owner's rulings below. With this design:

  | Stage (Sleeper) | Held | × 1.10 |
  | -- | -- | -- |
  | infer, streamed (D4) | 110.4 MiB | 121.5 |
  | infer + 128.2 MiB apply rows | 238.6 | 262.5 |
  | apply dry-run phase (schema + written-shape vector) | 128.1 | 140.9 |
  | save stage peak (schema + written vector + column AST + String + UTF-8 bytes) (D7) | 237.0 | 260.7 |
  | after save, response streamed from schema + written vector | 128.0 | 140.8 |
  | apply run stage: after save + 128.2 MiB run rows (root read without the schema, baseline in SQL, D8) | 256.2 | 281.8 |
  | **apply, worst stage** | **256.2** | **281.8** (pool 352) |

  Without D7, the save's read-back parse held 375.3 (412.8); without D8, the run's root read held 389.8 (428.8).
- REST inference callers, as of `a7a4c4c5d`: see D3a (the compiler's list). The executor re-checks it.
- `SourceReadLimits.scala` is 378 lines and `RestApiConnectorDriver.scala` 400: growth there is split out in this change.

## Goals / Non-Goals

**Goals:**
- The ticket's three cases, at the ticket's concurrency, are refused or wait their turn on a 1,536 MB heap, and the
  backend stays up.
- The column list and every response built from it are charged to the shared rows pool from before the column list is
  built until the response bytes have been written to the client (or the connection ends), released exactly once.
- Every refusal has a fixed message that names a limit and quotes no field name or value.
- Ordinary wide replies (Sleeper, the existing heap-spec shapes, Sheets header rows) infer exactly as today, and every
  response body is byte-identical to today's (owner ruling, `streamed-response`).

**Non-Goals:**
- Changing the pool sizes, the per-principal slot count, or the production heap (3 GiB container, 1,536 MB heap model).
- Bounding SQL, CSV, BigQuery or dataset schemas beyond today's limits.
- Any memory stage outside the paths below (owner ruling 2026-12-22, `run-reads-without-parse`: the last widening). Further
  uncounted stages go to LEFTOVERS in `workflow-state.md` for the follow-up; the stop rules count only the paths this change
  covers. Known leftovers: other reads of a wide source's row parse `inferred_schema` uncharged; the create/edit envelope
  carries the schema twice; pipeline create inside every apply reads each root twice with `findByIdOwned`
  (`PipelineCreateWrites.scala:103`, `:171`), parsing the stored schema each time, uncharged (the same cost as the run read
  D8 removes: 389.8 MiB peak on Sleeper), so a real Sleeper apply can still peak above the pool through that path; the apply
  keeps `CreateSourceResponse` objects (`ProposalResolveOps:123`) through the run (~23 MiB on Sleeper). The PR body states
  the create-time parse plainly.

## Owner rulings carried by this design

`extend-design-gate` (784c85: D4 + 4 per user, short send deadline), `deadline-60s` (f01129), `extend-design-gate` (c56e91:
one round 6), `streamed-response` (a61d4a: D4, byte-compatible), `no-readback-parse` (0ab3ca: D7), `run-reads-without-parse`
(e079f0: D8, last widening), `proceed-to-execution` (3d0003: round 6 refuted; its four change requests are written in below as
D3e, the task 3.5 run reds, the D4 marker and D8's shape check, and the evaluator and final skeptic check each explicitly).
Rulings a502d7 and f27e4f were the driver's own.

## Decisions

### D1. A per-reply column cap of 750,000, counted at the column sites

The new limits object (D6) defines `MaxReplyColumns = 750000`. `JsonFlattener.detectMapPaths`'s `classify` pass counts a
column where it records a real column name (the `hashes.add` sites, `JsonFlattener.scala:135/:139/:142`), not with
`addDistinct` (which also counts parent-only names). Past the cap it fails with `Left(TooManyColumnsMessage)` before
`fieldsOver` builds anything. Fixed message: "The response has more than 750000 different fields to make columns from; set
the root selector to a part of the response with fewer fields, or narrow the response". It is a read-limit error
(`isLimitError`), like `NestedNamesTooLongMessage`. The same pass sums `columnNameChars` (the JSON-counted length of every
column's full dotted name, top-level names included) and returns both counts with the map paths, without a second walk.

Why 750,000: Sleeper needs 656,710; an opt-in body is bounded at 750,000 values and every column needs a value, so the cap
never binds an opt-in read; it refuses only default-limit replies denser than any real source we know (the 930,000-field
flat case). The cap alone does not fix the ticket (the nested 100,000 and 197,000 cases are under it); D2 does. Because
`detectMapPaths` is shared, a preview or run of such a reply gets the same refusal (as HEL-2212).

### D2. The estimate: measured peaks per stage, fit to the worst caller

Charges are computed from `(columns, columnNameChars)` as `A × columns + B × columnNameChars + C`, one fit per charge kind,
each ≥ 1.10 × the measured PEAK of its stage (C2), across the shapes: flat 4-character fields, nested under a parent, long CJK
nested names (HEL-2205's 4,000-character key over 4,250 fields), long CJK top-level names, and Sleeper:

- `heldBytes`: what a request keeps until its response is written, at rest: the `InferredSchema`, plus, for callers that
  save (create, config edit, refresh, apply), the written `Vector[SchemaField]` (D7), plus the streaming state (one 64 KiB
  chunk, D4). No response objects, AST, String or whole byte array exist (D4).
- `buildBytes`: the building peak inside `fieldsOver` above the at-rest size (its `accByPath`, `walk`/`leaves` sequences,
  sorts and displayName strings), a transient sub-charge taken with the estimate and released when `fieldsOver` returns
  (driver ruling fceb4d, `split-held-transient`: one fit covering both made flat 4-character shapes, whose build peak is
  about 2.1x their at-rest size, price Sleeper at 247 MiB; plus the run's 128.2 MiB rows that is 375 > 352). Task 1.2 fits,
  each >= 1.10x every measured row (measurements.md, `SchemaChargeEstimateSpec`), in bytes per column / per name character
  + 1 MiB: held at rest 117/8 (Sleeper 155 MiB); build, the whole building peak, charged before the list is built and
  released when it is, 286/8 (Sleeper 261; the held runs' build transient binds, above the dry-run column); save extra
  158/7 (Sleeper 170.5). Sleeper apply stages: dry run 261; build 261 then 155; save 155 + 170.5 = 325.5; after save with
  the run's rows 155 + 141 = 296; all <= 352. Cost: a request already holding one wide root that builds a second can be
  refused busy (one Sleeper schema held + a second Sleeper build: 155 + 261 = 416 MiB); bounded and retryable, never an
  out-of-memory. The PR states it.
- `saveBytes`: the save stage's extra (the column's spray AST, its `compactPrint` String and the driver's UTF-8 send
  buffer), charged as a phase sub-charge before the write and released when the upsert completes (D3b, D7).
- `dryRunBytes`: a dry-run/check phase's schema and its `SchemaField` view, a phase sub-charge released at the phase end (D3b).

The counting pass itself runs inside `limited`/`withReads` (`RestApiConnectorDriver.scala:205`, `:212-218`), so the read's
parse reservation (or the large-read permit) covers it.

### D3. Charged to the source rows pool, one unit per request

Every REST inference charges against `SourceRowsPool.shared` (no new pool). The route that owns the response provides ONE
request-scoped, lazily opened schema unit per HTTP request: the unit (a request-bound `RowsHold`, `ClaimBudget.request()`)
is opened, and its small up-front claim (`SchemaClaimBytes`: `heldBytes` at 1,000 columns of 64 characters) taken, only
when the request reaches its first REST inference, before that inference's upstream request is issued, while the request
holds nothing else from the pool: the only acquisition in the request that waits. The wait is at most
`min(10 s, time left before the request timeout minus 1 s)`, counted from the request's start (a `RequestWindow` of start time and route timeout, which
`SchemaUnits.open/scoped/scopedIn` take: the default is the call itself, and a caller that opens late, `RefinementService` after its model call and the converse executor, passes the window it
captured at its own entry; the converse route's own 270 s timeout is `SchemaUnit.ConverseRequestTimeout`), so a late-opened unit is
refused busy with the curated message rather than Pekko's generic timeout. A request that never runs a REST inference never
opens the unit, so its SQL reads keep their own waiting `SqlRowsClaim` exactly as today. The hold reaches create and config
edit through a REST-specific `CreateSourceEnvelope` entry (mirroring `buildSql`). After the counting pass each charge is
taken on that unit without waiting (`RowsAccount.charge` → `RowsHold.grow` → `tryGrow`):

- does not fit the free pool → fails at once with `SourceRowsBusyMessage` (busy refusal);
- larger than the pool's whole capacity → fails with the fixed `TooWideMessage` ("The response's fields would take more
  than 352 MB to list as columns; set the root selector to a part of the response with fewer fields, or narrow the response").

Every later rows-pool acquisition in the request takes its claim budget from the unit (C3, HEL-1987 C1): once the unit is
open it always holds capacity (at least the up-front claim), so the budget is zero-wait (`ClaimBudget.perClaim(Duration.Zero)`)
and an acquisition that does not fit is refused busy at once. That covers a SQL root resolved in
the same request (D3c) and the pipeline run inside the apply requests (D3d). The REST driver's inference methods take the
unit as a REQUIRED parameter, so no REST caller reaches a fallback; the trait override (`ConnectorDriver.inferSchema`, shared
with BigQuery) opens a driver-owned unit only for non-REST callers.

### D3e. Sibling units in one request never wait (round-6 CR1)

The converse route runs every `tool_use` block of one hop concurrently (`ClaudeClient.sendWithTools` via `Future.traverse`;
`AssistantToolExecutor.scala:70-77`), so one request can hold several tool-call units (row 16) at once. A request-level
registry (the directive's request context) counts the request's open units: a unit opened while another unit of the same
request is open takes its up-front claim with a zero-wait budget and is refused busy at once when it does not fit (C3).
Only the request's first unit, opened while the request holds nothing, may wait. Each tool-call unit still closes when
its call completes or 80 s after it opened, and counts against the user's 4 open units (D4a). Spec (red today, i.e. with
the registry removed): two concurrent tool calls in one hop, the first holding capacity, the second's claim not fitting:
the second is refused busy at once without waiting, and fails against a variant whose sibling claim waits.

### D3a. Coverage is compile-checked at the service choke points

Every REST inference reached from a route goes through one of six service entry points: `SourceService.inferRest`
(`SourceInferTestOps`), the refresh op (`SourceRefreshPreviewOps`), `SourceService.createRest`, the config-edit re-infer
(`SourceConfigEditService` → `CreateSourceEnvelope`), `SourceService.dryRunRestSchema`, and `PipelineProposalAnalyze`'s
direct driver calls. Each gains a REQUIRED `SchemaUnit` parameter (no default), so the compiler lists every caller and each
must choose a scope. The table is the compiler's list (design gate round 4 probe A, raw output
`.concertino/scratch/HEL-2215/skeptic-design-4/probe-a-compile*.txt`; probe B confirmed every direct REST driver call sits inside
the six; round 5 checked it line by line). The executor re-runs the compile after adding the real parameter and records any
difference in `tasks.md` 3.2; a terminal not in this table is a defect to add, not to default.

| # | Compiler terminal | Route | Scope | Refusal |
| -- | -- | -- | -- | -- |
| 1 | `SourcePreviewRoutes:72` | `POST /api/sources/infer` (REST branch) | response-held, streamed | 503 / 422 |
| 2 | `SourcePreviewRoutes:114` | `POST /api/sources/:id/refresh` | response-held, streamed; save (D7) | 503 / 422 |
| 3 | `SourceRoutes:72` | `POST /api/sources` | response-held, streamed; save (D7) | `fetchError` |
| 4 | `SourceConfigEditRoutes:33` | config edit (PATCH) | response-held, streamed; save (D7) | `fetchError` |
| 5 | `PipelineProposalRoutes:50` | `POST /api/pipelines/apply-proposal` | response-held, chunked (D4c); dry-run phase (D3b); in-request run (D3d, D8) | existing per-root error shape |
| 6 | `CombinedProposalRoutes:51` | `POST /api/proposals/apply` | as row 5 | existing per-root error shape |
| 7 | `PipelineRoutes:55` | pipeline proposal analyze | work-scoped | 503 / 422 |
| 8 | `PipelineRoutes:41` | `POST /api/pipelines` | work-scoped | existing per-root error shape |
| 9 | `PipelineRoutes:103` | `POST /api/pipelines/:id/roots` | work-scoped | existing per-root error shape |
| 10 | `PipelineProposalRoutes:41` | `POST /api/pipelines/validate-proposal` | work-scoped | existing validate error shape |
| 11 | `CombinedProposalRoutes:42` | `POST /api/proposals/validate` | work-scoped | existing validate error shape |
| 12 | `PatchSetRoutes:42` / `:51` | patch-set apply / preview | work-scoped; apply's `resolveChecked` phase (D3b) | existing patch-set error shape |
| 13 | `RefinementService:143` | `POST /api/refinements` (LLM call, then preview: the unit opens late) | work-scoped | existing refinement error shape |
| 14 | `FirstRunDashboardService:141` | the first-run route | work-scoped; in-request run (D3d) | existing first-run error shape |
| 15 | `AssistantProposalOutcomeService:115/:141/:145/:170` | `POST /api/assistant-conversations/:id/proposals/:toolUseId/apply` | work-scoped; `checkStale` and `prewrite` phases (D3b); in-request run (D3d) | existing outcome error shape |
| 16 | `AssistantToolExecutor:308` / `:332` / `:365` | converse tools `propose_pipeline`, combined validate, `propose_patch_set` preview (270 s route) | tool-call-scoped: a unit per tool call (siblings in one hop never wait, D3e), closed when the call completes or 80 s after it opened | the tool's error result |
| — | `PatchSetApplyForward:87`, `ProposalCreateOps:22` (`PipelineService.create` inside another request) | nested | REUSE the enclosing request's unit; never open one. `ProposalCreateOps:22`'s roots are pre-resolved (`sourceId = Some`) and never infer | the enclosing route's |

The executor confirms (3.2) that `PipelineCreateWrites`/`PipelineRootWrites` (rows 8, 9) start no run in the request (none
found at planning: no `submit(` there); if one does, D3d applies to it.

### D3b. A phase whose schema is discarded releases its charge when the phase ends

Apply routes infer an inline REST root more than once in one request: proposal and combined apply's `prewrite` dry run
(`ProposalDryRunOps.dryRun`), patch-set apply's `resolveChecked`, and the assistant apply's `checkStale` (with `resolveChecked`
and the forward create: three inferences) all infer the root before the write (`createRest`) infers it again. A dry-run or
check phase charges `dryRunBytes` as a PHASE sub-charge, released (without waiting, at most once) when that phase's future
completes, before the write phase starts. The save stage's `saveBytes` is a phase sub-charge released when the upsert
completes (D7). Only `heldBytes` of an inference whose schema the response carries is held to the response.

### D3c. The SQL side of C3 is compile-checked

`SourceService.createSql`, `SourceService.dryRunSqlSchema` and the SQL branch of `PipelineProposalAnalyze` (`:284`) take the
same REQUIRED `SchemaUnit`; their `SqlRowsClaim` comes from it (`unit.sqlRowsClaim`: today's waiting `SqlRowsClaim.default`
while the unit is not open; zero-wait once it is). A SQL-only request never opens the unit and waits exactly as today.

### D3d. The pipeline run inside an apply request claims through the request's unit (round-5 fix)

Proposal, combined, first-run and assistant apply run the new pipeline inside the request
(`ProposalCreateOps.scala:90` `pipelineRunService.submit` → `PipelineRunExecutor:273` → `InProcessExecutionBackend:57-65`
`engine.newRunHold(truncationSink.claimBudget, group = true)` then `hold.claim(engine.groupClaim(claims))`). When the run is
started inside a request whose unit is open, its `TruncationSink` gets the unit's zero-wait claim budget instead of
`ClaimBudget.request()`: the group claim never waits while the request holds capacity (C3), and a run whose rows do not fit
the free pool is refused busy at once and rolled back (`finishPipeline` → `rollbackAll`), as any busy run is today. A run
started outside a request (scheduled, auto-run, `POST .../runs`) is unchanged. On Sleeper the worst stage is 256.2 MiB
(281.8 × 1.10, Context), so a Sleeper apply fits an empty pool.

### D4. The response is streamed from the schema, byte-identical, held until written

The routes whose response carries a column list (rows 1–6) no longer build the response's spray AST, String or byte array.
A `SchemaJsonStream` writer emits the response as ~64 KiB `ByteString` chunks from a lazy iterator: the response is printed
with each column-list array replaced by a placeholder token (the shell is small), the shell is split at the placeholders, and each array is written element by element with the real element format (`InferredFieldResponse`'s
`jsonFormat4`) between the shell's parts. Key order, omitted `None`s and escaping are therefore the formats' own. The token is RANDOM per response (a fresh UUID-based
string per placeholder) and the writer asserts that each token occurs exactly once in the printed shell before splitting;
if not (a user string equal to the token), it fails the response rather than misplacing an array (round-6 CR3). A spec puts
a token-shaped string in a user-controlled shell field (a source name) and asserts byte identity, and a mutation that uses a
fixed token or skips the once-check fails it. Probe 7
showed it byte-identical to `compactPrint` on Sleeper (64,668,525 bytes, same SHA-256), a normal 14-field response with
escapes, a control character and non-ASCII names, with and without `pagingNotice`, and the empty schema; held 110.4 MiB
(schema 110.1 + 0.3).

The route directive (e.g. `schemaHold { unit => ... }`, inside the path/method match so a rejected request never claims)
provides the lazy unit (D3) and maps the route result with `mapRouteResultFuture`:

- a strict response (rows 1–4): `HttpEntity.Default(contentType, length, source)` with the same status and content type;
  `length` comes from a counting pass of the same deterministic writer (no bytes kept), so `Content-Length` is unchanged;
  `source` is the chunk iterator, watched with `watchTermination`; the unit closes when it terminates (last chunk pulled,
  failure, connection dropped). Backpressure keeps the charge until the bytes are written (one chunk at a time; a
  single-element source would complete when pulled, pekko-stream 1.1.3 `GraphStages.scala:141-144`, `:287-289`). A response
  that carries no column list (a refusal, a SQL branch) is passed through unchanged and the unit (if open) closes at once.
- send deadline (owner ruling `deadline-60s`): the source completes within `min(60 s, 80 s − time since the unit opened)`
  (`completionTimeout`); a client that has not taken it all has its stream failed, Pekko aborts the connection, and the unit
  closes through the watch.
- a rejection, an exception or a failed future: the unit is closed at once.
- backstop: Pekko drops a response it never renders (the client disconnected first, or the route outlived its request
  timeout; pekko-http 1.1.0 `HttpServerBluePrint.scala:307-310`, `Http.scala:374`). When the unit opens it schedules its own
  `close()` at a FIXED 80 s (`SchemaUnitMaxSeconds`: 20 s request timeout + 60 s deadline), independent of the route's own
  timeout. A charge attempted on a closed unit is refused busy. Close is idempotent; no charge outlives 80 s.

### D4c. The apply routes stay chunked and stream their column lists too

Rows 5 and 6 answer through `RunResponseMarshalling.chunkedJson` (HEL-1693), which builds the whole `JsValue` tree first
(`writer.write(value)`) and only then prints it piece by piece: the `sources[].inferredSchema` arrays would cost their full
AST. These routes keep `HttpEntity.Chunked` and the same pieces mechanism for everything else, but each
`sources[].inferredSchema` array is spliced in by the D4 writer from the written vector (D7) instead of being a tree node.
The chunk stream gets the same send deadline and termination watch; never `toStrict`. Specs hold the body byte-identical to
`CompactPrinter(writer.write(value))` (the existing printer-equivalence spec's comparison) for an apply with a wide inline root
on BOTH apply routes, including combined apply's nested `pipeline.sources[].inferredSchema` (round-6 CR3).

### D4b. Send deadline: 60 s (owner ruling `deadline-60s`)

Response sizes are unchanged (byte-identical): Sleeper infer and refresh about 59 MiB; create and config edit about 117 MiB
(the envelope carries the schema twice). Throughput needed inside the deadline, if the backend's TCP peer is the client:

| Deadline | infer / refresh (59 MiB) | create / config edit (117 MiB) |
| -- | -- | -- |
| 30 s | 16.4 Mbit/s | 32.8 Mbit/s |
| 60 s | 8.2 Mbit/s | 16.4 Mbit/s |

The owner chose 60 s total: a Sleeper infer or refresh finishes down to about 8.2 Mbit/s; a Sleeper create or config edit
needs about 16.4 Mbit/s, and a slower client has its connection dropped AFTER the source is saved (it finds the source on
reload). In production Cloud Run's front end is the backend's TCP peer and may read faster (not verified).

### D4a. One user holding the pool (owner ruling)

Each user may hold at most 4 open schema units at once: a NEW `PrincipalSlots` instance (capacity `PerPrincipalSlots = 4`)
keyed by the calling user's id, separate from `DefaultReadPools.shared.slots` (keyed by connector owner, gating reads); a
5th is refused busy at once; the slot is released exactly when the unit closes. Worst case, accepted by the owner: a user
with a client that never reads can make other accounts' rows reads busy for up to 80 s per open charge, 4 at once, and
repeat. No per-user byte cap (it would refuse Sleeper).

### D5. Statuses by route

- Infer, refresh, analyze: busy → 503 with `Retry-After`; too many columns / too wide → 422 (`SourceReadRefusal`, via
  `isLimitError`/`isBusyError`).
- Create (201) and config edit (200): the refusal text goes into `fetchError`; the source is still created/updated without
  a schema (HEL-2212's wording).
- Every other route: the error shape it already uses for a root's read-limit refusal (D3a table).

### D6. Refusal text never quotes a field; file length

Both new messages are fixed strings built from constants only. A spec runs a refused inference whose field names are a
unique marker and asserts the marker appears in neither the response body nor any captured log line (the HEL-2212
log-capture pattern), including the ERROR line Pekko logs when the send deadline aborts a stream. New limits go in a new
object (e.g. `domain/engine/SchemaReadLimits.scala`) referenced from `SourceReadLimits.isLimitError`; growth in
`RestApiConnectorDriver.scala` (400) is offset by moving the inference paths to a helper. Every file this change creates or
grows stays ≤ ~400 lines, tests included.

### D7. The save answers from the vector it wrote (owner ruling `no-readback-parse`)

Create, config edit and refresh save through `DataSourceRepository.upsertInferredSchema` (`DataSourceWriteOps`), which
updates `(inferred_schema, updated_at)` and then reads the whole row back, so `rowToDomain` parses the 29 MB column again
(Sleeper: 375.3 MiB held). The upsert instead reads the row back with every column EXCEPT `inferred_schema` (a projection)
and sets the returned `DataSource`'s `inferredSchema` to the vector it just wrote. Every other field (`updated_at`, config,
tag, paging fields) still comes from the database. Probe 8 proved the written vector equal to the vector read back through
a real `jsonb` round trip, and the source response's `inferredSchema` bytes identical (same SHA-256), for a normal create,
a normal edit with overrides, a Sleeper create and a Sleeper edit with overrides. The executor repeats that proof with the
real repository on the lane DB (task 4.2a); any field the read-back supplied that the written vector does not is a stop.

### D8. The run reads its root without the schema, and the drift baseline is copied in SQL (owner ruling)

- Root read: `PipelineRunSupport.resolveAllRootDataSourcesInternal` (`:132`, `findByIdInternal`) reads each root with a
  projection that leaves out `inferred_schema` (the `DataSource` carries an empty vector) and selects one SQL shape flag:
  the column is an array whose every element is an object with a string `name` and a string `type`, exactly the condition
  under which `schemaFieldJsonFormat.read` succeeds (probe 9's `ok` clause). When the flag is false the read falls back to
  today's full `findByIdInternal`, which throws in the column mapper exactly as today, so a run whose stored schema does not
  parse still fails, the same way (owner ruling 3d0003; round-6 CR4). A spec proves it on the four parse-failure shapes. Nothing in the run reads a root's
  `inferredSchema` (`git grep '\.inferredSchema'` over `domain/engine`, `infrastructure/execution` and the run services at
  `a7a4c4c5d`: no run-path use); the executor re-checks and proves a run's outputs, rows and stored run record unchanged.
- Drift baseline: `RunSucceededWritesChain.baselineUpsert` (`:269-275`) today reads the owner-visible source
  (`findByIdOwnedByInternal`), parses it with `schemaFieldJsonFormat`, `compactPrint`s it and writes
  `pipelines.last_source_schema` (a parse failure writes nothing through its `recoverWith`; a missing or not-owned source
  writes `[]`). It becomes ONE SQL statement in the same context as today's write (user context for the owner's run,
  privileged for an editor's admitted run), that copies the owner-visible `inferred_schema` and normalises it exactly as the
  format's read then write would: legacy types `number`/`double` → `float`, `long` → `integer`, `date` → `timestamp`; a
  type outside `DataFieldType.CanonicalWireValues` (built from the constant) → `string`; only `name`, `type` and a boolean
  `nullable` kept; element order kept; an empty array → `[]`; a missing or not-owned source → `[]`; any element that is not
  an object, or has a non-string `name`/`type`, or a non-array column → no write. Probe 9 proved the stored `jsonb` text
  identical to today's path, and the vector the drift comparison parses equal, for 14 edge cases (canonical, legacy
  synonyms, unrecognised and cased types, extra keys, non-boolean `nullable`, empty, unicode/escapes, duplicate names, four
  parse-failure shapes, missing and not-owned source) and for Sleeper (31,882,663 bytes). Today's read logs a WARN for each
  element whose persisted type is not canonical after `canonicalizeLegacy`; the statement also returns those elements' `name`
  and raw `type` only (a small result, no parse of the column), and the code logs the same WARN line for each, so the log is
  unchanged. A log-capture spec compares the lines before and after. If that cannot be made identical, the PR names it as
  the one known difference. The
  executor repeats the before/after with the real code on the lane DB (task 4.2b).

### D9. The parse estimate prices the column count of a wide object (owner ruling `refit-parse-estimate`, escalation b1c80b)

**What was measured** (`SchemaParseCountMeasure`, raw: `red-evidence/b1c80b-measure-b-old-estimate.txt`, `...-c-new-estimate.txt`; same method as
HEL-1961's `DefaultReadHeapSpec`, whose readings it reproduces to 0.2 MiB on S5e/S1/R2): the live set while a default-limit reply's parse
reservation is held is the parsed tree, its decoded text during the parse, AND the structures `JsonFlattener.detectColumns` builds over the tree
(one `LevelEntry`, one linked-map entry, one hash code per distinct name), because the reservation is released only when the read's future completes,
after inference. The HEL-1961 estimate prices the tree. For a reply that is ONE wide object the count pass adds 163-213 B per key
(flat 700k: 115 -> 237 MiB; X1 708k: 118 -> 244 MiB; nested 100k: 16 -> 34.5 MiB; flat 930k, stopped by the column cap at 750k: 150 -> 302 MiB), a
sampler floor (a transient can only be under-stated). Estimate over live set of the OLD formula: nested 100k 0.56, flat 700k 0.57, flat 930k 0.59,
X1 0.61; every ordinary shape (S5a-S5g, S1, S2, R1-R4, Sleeper) 1.11-1.47. The old estimate did underprice, so route A applies.

**The change.** `SourceReadLimits.estimateParseBytes(values, keys, bodyBytes)` becomes `estimateParseBytes(values, keys, bodyBytes, widestObject)`:

| | formula |
| -- | -- |
| old (HEL-1961 D2) | 82 B x values + 82 B x keys + 4.25 B x body bytes |
| new | the old formula + 240 B x `widestObject` |

`widestObject` is the key count of the widest single JSON object in the body, counted by the same one-pass `JsonValueScan` (`scanWide`; a
fixed 64-slot array of per-level counters, O(1) memory; a body nested deeper than 64 levels shares the last slot, which only over-states). 240 is the
largest measured per-key cost (213) at 1.10x. The term is zero for a body of narrow objects, so an estimate never goes below the old one.

| shape | values / keys / body / widest | live set (MiB) | old estimate | new estimate |
| -- | -- | -- | -- | -- |
| nested 100k (the ticket's nested100k16 reply) | 100,002 / 100,001 / 0.86 MiB / 100,000 | 34.5 | 19.3 (0.56x) | 42.2 (1.22x) |
| nested 197k | 197,002 / 197,001 / 1.69 MiB / 197,000 | 36.1 parse, ~72 extrapolated with the count | 38.0 | 83.1 |
| flat 100k | 100,001 / 100,000 / 0.86 MiB / 100,000 | 17.0 | 19.3 | 42.2 |
| flat 700k | 700,001 / 700,000 / 6.0 MiB / 700,000 | 237.4 | 135.0 (0.57x) | 295.2 (1.24x) |
| flat 930k | 930,001 / 930,000 / 8.0 MiB / 930,000 | 302.4 | 179.4 (0.59x) | 392.2 (1.30x) |
| X1, one object of 708,310 short keys | 708,311 / 708,310 / 8.0 MiB / 708,310 | 243.6 | 144.8 (0.61x) | 306.9 (1.26x) |
| Sleeper | 691,030 / 678,474 / 14.0 MiB / 12,229 | 124.5 | 166.5 | 169.3 |
| S5a, S5b, S5d, S5e, S5g, S1, S2, R1-R4 (the HEL-1961 fit shapes) | widest 0-40 | 43.1-326.7 | unchanged | unchanged (+0.00 to +0.01 MiB) |

**How the HEL-1961 read limits change** (nothing else moves: the 384 MiB budget, the 384 MiB parse pool, the 256 MiB body pool, the scan, the
messages and the order of checks are as before):
1. A default-limit reply whose estimate now exceeds the 384 MiB budget is refused "too dense" before it is decoded. Only a reply with a very wide
   single object can newly cross it: 384 MiB / (82 + 82 + 240 + 4.25 x 9 B) is about 910,000 keys of one object at 9 body bytes a key (936,000 at the 6-byte minimum). The
   ticket's flat 930,000-field reply (8.0 MiB, 392.2 MiB) is newly refused too dense on every read path (run, preview, infer); before, it was read and
   only the infer/column count refused it (more than 750,000 columns). A run of such a source read all 930,000 keys before and is refused now. No
   ordinary reply (an array of rows, an envelope, Sleeper at 14 MiB, the 25,000-row S2) changes by more than 0.01 MiB, and none is newly refused.
2. A reply with a wide single object waits longer for the parse pool, because it reserves more: at 700,000 keys 295.2 MiB instead of 135.0, so the 384 MiB
   pool admits one at a time instead of two; at 100,000 keys 42.2 MiB instead of 19.3, nine at once instead of nineteen. The measured live set of those
   replies is 1.8x what the old estimate reserved, so the old pool over-admitted them.
3. `JsonValueScanSpec`, `DefaultReadHeapSpec` (the production estimate against the budget and the empty pool, every shape) and `DefaultReadPoolsSpec`
   are unchanged in what they assert; `ParseEstimateFitSpec` pins the estimate at 1.10x of every row above and at or above the old formula, with the
   old formula (the width term set to 0) failing it (`red-evidence/b1c80b-estimate-spec-mutation-old-formula.txt`).

**Round 2 (security review finding): the width is the distinct keys of a level, not the widest object.** `detectColumns` builds one entry per DISTINCT key among all
the objects of a level (an array of rows is one level), and builds the whole level before the 750,000-column cap can refuse, so 25,000 rows of 28 keys that no two rows share
(700,000 columns, widest object 28) measured 186.2 MiB live against a 137.0 MiB estimate (0.74x; 0.59-0.74x over five shapes). Final formula:
`82 B x values + 82 B x keys + 4.25 B x body bytes + 240 B x width`, where `width = max(keys of the widest single object, distinct keys at the widest nesting depth)`.
`JsonValueScan.scanWide` counts the distinct keys with a fixed 1 MiB bit set (key hashed with its depth, new bits counted per depth, collision-corrected by linear counting),
so the scan stays one pass and O(1). The suggested route (i) (total keys at one depth) was rejected: it prices S5a (1,048,576 repeats of key `a`) at 452 MiB, newly over the
384 MiB budget. Every ordinary measured shape keeps its estimate to the digit (table in `measurements.md`); the disjoint shapes now price at 1.26-1.60x of the live set.
A body of 100,000 rows x 9 distinct keys (8 MiB, 900,000 columns) estimates 387.9 MiB and is refused too dense, where before it was refused by the column cap after the build.

**Round 3 (two security findings relayed by the driver, both verified).** Final formula:
`82 B x values + 82 B x keys + 4.25 B x body bytes + 240 B x width`, `width = max(keys of the widest single object, distinct (depth, key) pairs summed over every nesting depth)`.
- *S1, attacker-computable collisions (real).* Round 2 hashed keys with unkeyed FNV-1a into the seen bit set. `JsonValueScanAdversarialSpec` builds, offline, 65,536 different
  96-character keys that all share one FNV-1a hash (a chain of 16 birthday-searched 6-character block pairs) and sends them as the keys of 65,536 one-key rows: the scan reported
  width 1 (65,536 true), and the estimate 42.7 MiB against 54.8 MiB for the same body with ordinary keys (red: `red-evidence/d9r3-s1s2-adversarial-spec-red.runner.txt`). Fix: SipHash-2-4
  (`SipHash24.scala`, a small file, no new dependency; checked against the published vectors for 0-8 bytes and, when Guava is on the test class path, against its SipHash-2-4 over lengths 0-70)
  under a key drawn from `SecureRandom` once per process, 64 bits kept until the bit index, the depth mixed in after the hash. The crafted set scans to within 5% of its 65,536 keys under four explicit keys
  (`JsonValueScanAdversarialSpec`). The bit set is now sized to the body (the next power of two at or above the body's bytes, 2^16 to 2^23 bits; a key takes at least 4 bytes), so a small
  body no longer allocates and zeroes 1 MiB (evaluation-1 non-blocking note).
- *S2, one level priced while several are live (real).* `JsonFlattener.detectColumns.classify` builds a `LinkedHashMap` of one entry per distinct key of a level and recurses from inside its
  loop over that map, so the maps of the levels on the current path stay live together (up to `MaxDepth` = 10 of them; a key shared by every row, which keeps the level from being classified
  MAP, is what lets the recursion go on). A body wide at every level (`nw2500x30x8`: 2,500 rows, each 8 levels deep, 30 row-specific scalar keys at each level, the shared key `n` to descend;
  `nw3000x24x10`) measured 181.3 and 197.5 MiB live against estimates of 137.2 and 161.5 (0.76x, 0.82x, `red-evidence/d9r3-nw-measure-before.txt`). The width is now the distinct (depth, key) pairs summed over
  all depths (an upper bound of what is held at once: it counts every level's global distinct keys although a level's map holds only the keys under one parent, and it counts array-wrapper depths
  and depths beyond `MaxDepth` that the column count never reaches; both only over-state). Estimates 257.3 and 309.8 MiB: 1.63x and 1.67x of the live set (1.42x and 1.57x against the
  larger reading). The rejected alternative, releasing a level's entries before recursing, would change `detectColumns`'s structure for the 8x tail only and was not needed.
- *Ordinary replies, estimate before and after (MiB, `red-evidence/d9r3-estimates-{before,after}.txt`):* flat100k 42.2 -> 42.2, flat700k 295.2 -> 295.2, flat930k 392.2 -> 392.2, nested100k 42.2 -> 42.2,
  nested197k 83.1 -> 83.1, S5a 280.0 -> 280.0, S5b 362.0 -> 362.0, S5d 261.1 -> 261.1, S5e 256.2 -> 256.2, S5g 362.0 -> 362.0, S1 53.7 -> 53.7, S2 70.5 -> 70.5, R1 59.6 -> 59.6, R2 125.6 -> 125.6,
  R3 140.1 -> 140.1, R4 112.7 -> 112.7, X1 307.0 -> 306.9, dj25000x28 297.1 -> 297.1, dj26000x28 309.0 -> 309.0, dj27000x28 320.9 -> 320.9, dj100000x9 387.9 -> 388.0 (still over the 384 MiB budget, as in round 2),
  Sleeper 169.3 -> 169.4 (the keys under the players now add to the 12,229-key object: 12,337). Nothing ordinary is newly refused.
- *Real path* (`SchemaReplyFixedHeapSpec`, `RestRequestIssuer.issuePage`, -Xmx1536m, 256 MiB other data, one shared pool, 16 workers; `red-evidence/d9r3-{before,after}-*`): `nw2500x30x8` before 3 completed, 13 refused,
  0 OOM (peak used heap 1527 MiB); after 16 completed, 0 refused, 0 OOM (the larger estimate lets the parse pool admit fewer at once; the rest wait their turn). `nw3000x24x10` before 1 completed, 15 refused, 0 OOM
  (1533 of 1536 MiB); after 5 completed, 11 refused, 0 OOM. No out-of-memory error was reproduced before the fix on the real path either: the finding stands as a measurement (0.76x, 0.82x) and the
  near-limit used heap, not as an OOM, as in round 2. flat3, flat4, nested100k16, nested197k4, dj25000/26000/27000x28 after: unchanged from round 2.

**What the refit did not change, stated plainly.** The real-path `nested100k16` run-out-of-memory of ruling b1c80b came from the harness
(`SchemaReplyFixedHeapSpec` handed `SchemaUnits` its pool by name, which built a new 352 MiB pool for each of the 16 workers, so nothing gated them).
With one shared pool the OLD estimate already passes all four cases (`red-evidence/b1c80b-oldestimate-sharedpool-*`, two runs each) and the new
estimate passes them too (`b1c80b-green-sharedpool-*`). The refit stands on its own measurement (the old estimate priced a wide object at 0.56-0.61
of its live set).

## Risks / Trade-offs

- Stop points (C1, C4): Sleeper's worst apply stage measures 281.8 MiB of 352 with the margin; task 1.2 re-measures with the
  real code. If a fitted charge for Sleeper, the worst apply stage, or the ticket's cases at -Xmx1536m (task 4.3) do not
  fit, the executor stops and reports — numbers are an owner decision. Only paths this change covers count (last widening).
- Wide inference now competes with run/preview rows for one pool: a large inference can make a concurrent run's root busy.
  Accepted: busy is bounded and retryable.
- Only the up-front claim queues; a wide reply is refused busy rather than queued when the pool is momentarily full.
- A client that never reads keeps its charge for at most 80 s (D4a); a slow client on a Sleeper-sized create or config edit
  is dropped after the save (D4b).
- Two copies of the type canonicalisation (Scala `canonicalizeLegacy` and the D8 SQL): a spec pins them together over
  every legacy synonym and every canonical value, so adding a synonym on one side fails the build.
- The streamed writer and the shell split must stay in step with the formats: the byte-equality specs (D4, D4c, D7, D8) are
  the guard, each failable by mutation.
