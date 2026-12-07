## Context

HEL-1987 (2d8b6844b; archived `2026-12-06-bound-instance-source-read-heap`, design D2-D5, D9, D12) prices kept rows in
one 352 MB `SourceRowsPool.shared`. A loader unit (`RowsHold`) makes ONE waiting claim while it holds nothing (C1
there), under a `ClaimBudget`: an absolute 10 s deadline for a request (`ClaimBudget.request()`), or 30 s per claim for
background units. Past a request deadline `acquire` is try-only. The engine injects its pool
(`EnginePreReadOps.rowsPoolOverride`).

`SqlConnectorDriver.runGuarded` (~213-236) already gives a direct call its own unit when no `rows` hold is passed:
`new RowsHold(SourceRowsPool.shared, ClaimBudget.request())`, claiming `sqlClaimBytes(maxRows, driverReserve, budget)`
before any connection and closing the unit when the read ends. A refusal is `SqlRowsBusyException(SourceRowsBusyMessage)`;
`failureMessage` turns it into the curated text, `isBusyError` recognises it, and `SourceReadRefusal.connectorFailure`
answers `503` + `Retry-After`. Missing: a seam for pool and budget (a spec could hold `SourceRowsPool.shared` itself, but
a global pool held full would interfere with other suites in the same JVM, and `ClaimBudget.request()` is fixed at
10 s), and route specs (HEL-1987 tasks.md 2.6 left SQL refresh/preview/infer unwritten). HEL-1864 (53d48b7cc) changed
`connect` (tlsMode, pool fingerprint), not the claim path.

## Goals / Non-Goals

**Goals:** enumerate the direct callers per driver call site and per route; give each its claim on an injectable
pool and budget; pin each route's busy outcome with a spec whose red discriminates the claim; state every residual.

**Non-Goals:** any user-visible behaviour change (no new busy mode, no new status, no shape change); one budget per
multi-read request (D3, a residual); REST direct reads; pool internals (HEL-2001); claim sizing, capacity, waits, messages.

## Decisions

### D1. The inventory (driver call sites verified by skeptic rounds 1-2; the D6 guard keeps it complete)

| # | Driver call site | Entry | Reached from |
|---|------------------|-------|--------------|
| 1 | `SourceRefreshPreviewOps.refreshSql` | `inferSchemaPooled` | source refresh |
| 2 | `SourceRefreshPreviewOps.previewSql` | `executePooled` (10 rows) | source preview |
| 3 | `SourceInferTestOps.inferSql` | `inferSchema` | `POST /api/sources/infer` (SQL) |
| 4 | `PipelineProposalAnalyze.resolveInlineSourceSchema` | `inferSchema` | `POST /api/pipelines/analyze-proposal` |
| 5 | `SourceService` createSql → `CreateSourceEnvelope.build(SqlConnectorDriver, ...)` | trait `inferSchema` | `POST /api/sources`; proposal apply (`ProposalResolveOps.resolveSqlSource`) via `PipelineProposalRoutes` and `POST /api/proposals/apply` (`CombinedProposalService`); `POST /api/pipelines` inline roots and `POST /api/pipelines/:id/roots` (`PipelineRootWrites.resolveInlineRootSourceId`); patch-set apply (`PatchSetApplyForward` → `PipelineService.create`: assistant, refinement) |
| 6 | `SourceConfigEditService` → `CreateSourceEnvelope.build(SqlConnectorDriver, ...)` | trait `inferSchema` | `PATCH /api/data-sources/:id` with `config` |
| 7 | `SourceService.dryRunSqlSchema` via `PipelineRootDryRun` | `inferSchema` | proposal validate/apply (`PipelineProposalService`, also via `POST /api/proposals/validate|apply` and the assistant's propose tools); patch-set preview and apply resolver (`PatchSetPipelineResolvers`: `POST /api/patch-sets/preview`, `POST /api/refinements`, the assistant's patch-set tool) |
| 8 | `ConnectionTest.run` → `testConnection` | `SELECT 1` probe | `POST /api/sources/test` (SQL); the assistant `test_connection` tool (`AssistantToolExecutor` → `sourceService.testSql`) |
| 9 | `SqlConnectorDriver.fetch` (unpooled) | trait `ConnectorDriver.fetch` | no production caller; three test specs |

Row 8: residual, the probe never runs the configured query and keeps no rows, so it takes no claim. Row 9: kept
(deleting it changes the trait), default seam values; not in the main-tree guard (no production caller). No background caller exists; the
engine (`EngineSourceLoadOps` → `fetchPooled` with a non-null hold) is a loader unit already. Every multi-read path is a
sequential `foldLeft` and each read's unit closes before the next claims, so no direct read waits while its request
holds a unit (C1 holds).

### D2. The seam: the driver's own unit takes pool and budget from the caller

`runGuarded`'s own-unit branch is built from a small value, e.g. `SqlRowsClaim(pool: WeightedReadPool, budget: () =>
ClaimBudget)` with default `SqlRowsClaim(SourceRowsPool.shared, () => ClaimBudget.request())`; the budget is created
when the read starts, exactly as today. The driver still creates, claims and closes the unit. Read entry points gain a
defaulted parameter; `CreateSourceEnvelope` reaches it through a SQL-specific overload; no `ConnectorDriver` trait
change. `SourceService` gains one constructor seam `sqlRowsClaim: SqlRowsClaim = SqlRowsClaim.default` (beside
`sqlResolveHost`/`sqlIsBlocked`) used on rows 1-7, including `SourceConfigEditService` (built from `SourceService`) and
`PipelineProposalAnalyze` (Option-guarded on `sourceService`; a null service falls back to the default). A spec
injects a small pool held full and a short budget (`ClaimBudget.requestDeadline(wait)`). Production is unchanged.

### D3. Residual: each direct read has its own request budget

Each direct read keeps the 10 s budget it has today, started at that read. A request that makes several direct SQL
reads therefore does not share one deadline: proposal validate/apply and patch-set preview/apply (their dry-run folds
do not short-circuit on a `fetchError`, and apply then re-reads in create), `POST /api/pipelines` with several inline
SQL roots, and an assistant converse turn with several tool calls. Under a full pool those waits add (N x 10 s, 2N on
an apply), so this violates HEL-1987's "a load awaited by an HTTP request SHALL wait less than the request timeout" for
N >= 2 (N >= 1 on apply) and the client gets Pekko's generic timeout while the server continues. This is PRE-EXISTING
(main today). Fixing it means threading one budget through about ten service entry points (named in
skeptic-design-2.md CR1) and accepting a new try-only busy mode, which the owner must rule on; it exceeds this ticket's
triage (effort small). Offered as a follow-up at Delivery with that evidence; not changed here.

### D4. Busy outcome per route (pinned as it is today; no mapping changes)

AC3's `503` + `Retry-After` is met for rows 1-4. Rows 5-7 keep the shapes the owner-ruled HEL-1964 requirement ("A
read-limit refusal answers one status on every source-reading route") keeps for routes that do not fail on a read
error; that requirement is why AC3 cannot apply there. The exceptions D4 finds to that requirement's own text (no
message on validate/preview, a dropped message on create) are written into this change's spec delta as residuals.

- Rows 1-4: `503`, `Retry-After: BusyRetryAfterSeconds`, message exactly `SourceRowsBusyMessage`.
- Row 5 via `POST /api/sources` and row 6: saved, the envelope carries the message as `fetchError`.
- Residuals (shapes HEL-1964 kept for every inline fetch failure; changing them is user-visible and offered as a
  follow-up with D3): proposal validate answers `200 {valid: true}` with NO busy signal unless an Output's
  `fieldMapping` depends on the busy root, then `400` "could not read the source schema (<busy message>)"
  (`PipelineCreateDryRun`); proposal apply answers `201` with a blocked run carrying the message; combined apply adds
  its dashboard on that; `POST /api/pipelines`, `addRoot` and patch-set apply DISCARD the `fetchError`
  (`resolveInlineRootSourceId` keeps only the id), so the source is saved with an empty schema; patch-set preview and
  refinement behave like proposal validate (the resolver passes the busy root's `fetchError` only to `checkOutputs`,
  `PatchSetPipelineResolvers:156-168`: the edit resolves silently unless an Output depends on that root, else it is
  refused with the schema-read error); assistant tools return whatever the service they call returns.

### D5. Residual: a request's direct reads and its run have separate budgets

Proposal apply (and any route that runs a pipeline synchronously after direct reads) creates its run's unit with
`ClaimBudget.request()` in `TruncationSink`; waits add. Part of the D3 follow-up.

### D6. Specs (red first, recorded per spec)

- No-connection discriminator (standing C1): without the claim a read against a full pool still connects and then
  fails busy at its first row charge, so status and message cannot tell the claim apart. Validation ALSO resolves the
  host before any read (`SourceConfigValidation.sql` → `checkConfigEgress`, on create, the inline dry run and config
  edit), so each spec asserts `sqlResolveHost` calls equal EXACTLY its stated validation-time count: 0 for refresh,
  preview, infer and analyze; 1 per `validateSqlCreate` on create, config edit and each inline dry run; on proposal
  apply one for the dry run plus one for `createSql` per root. A connection attempt (`connect`,
  `SqlPooledAccess.withConnection`) adds +1 per read, which is what each mutation must show. The executor may instead
  count connect attempts at a seam validation never touches; either way each spec states its expected number.
- Route specs for rows 1-4 (real routes) and rows 5 (`POST /api/sources`) and 6 (config PATCH): injected small pool
  held full and a short injected budget (e.g. 1 s); outcome per D4; nothing held after; the discriminator above; and
  completion well under 10 s (e.g. < 5 s), so an implementation that ignores the injected budget fails.
- Residual specs pin the D4 outcomes the spec delta now writes, with the discriminator: proposal validate (silent
  `200`, and the `fieldMapping` `400`), proposal apply (`201` blocked with the message), `POST /api/pipelines`
  (saved, empty schema, no message) and patch-set preview. Combined validate/apply, `addRoot`, patch-set apply and the
  assistant tools call the same service functions (`PipelineProposalService.validate/apply`,
  `PipelineRootWrites.resolveInlineRootSourceId`, `PipelineRootDryRun`), so they are covered at that layer.
- Real bound: SQL refresh through a bound HTTP server over `SourcePreviewRoutes` and a `SourceService` built with the
  seam (the `SourceReadLimitSourceStatusSpec` pattern; `ApiRoutes`/`ApiRoutesPipelineWiring` do NOT thread the seam),
  pool held full at the real 10 s budget: `503` before 20 s.
- Inventory guard (labelled a guard): scans `backend/src/main/scala` for a call of
  `SqlConnectorDriver.(inferSchema|inferSchemaPooled|execute|executePooled|fetch|fetchPooled)` or `SqlConnectorDriver`
  passed as a `ConnectorDriver` argument (`CreateSourceEnvelope.build(SqlConnectorDriver`, `ConnectionTest.run(SqlConnectorDriver`),
  and asserts the (file, entry) set equals: rows 1-7 of D1, row 8 (`SourceInferTestOps`, `ConnectionTest.run`), and
  the engine site (`EngineSourceLoadOps`, `fetchPooled`). `validateConfigShape`/`checkConfigEgress` references do not
  match. Row 9 is not in it (main tree has no caller). Red recorded under one added call.
- Guard: the connection test unaffected by a full pool.
- Mutations recorded red per spec: no claim in the own-unit branch; the injected pool ignored (claim on `shared`).
- `SourceRowsDeadlockSpec`, `SourceRowsRefusalSpec`, `SourceRowsSqlSpec`, `SourceRowsRunSpec` and the HEL-1964/1864
  suites stay green.

## Risks / Trade-offs

- D3 and D4 leave known defects (multi-read waits add past the request timeout; validate's silent `200`; the create
  discard) in place, by choice, stated here, in CLAUDE.md and the PR, and offered as follow-ups.
- The guard is a source scan; the route specs carry the proof.

## Planner Notes

- Self-approved: no user-visible change; the ticket's AC allows "the residual is stated with a reason", and D3/D4 are
  that. Rounds 1-2 showed a per-request budget touches ~10 entry points and adds a new busy mode needing an owner
  ruling, beyond the triaged effort. The connection-test residual; keeping `fetch`.
- The premise was partly stale (the claim exists; the seam and the specs do not): see `ticket.md`.
