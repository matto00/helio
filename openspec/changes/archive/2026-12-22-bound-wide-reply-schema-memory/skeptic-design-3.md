## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6 (the change dir is untracked; no code diff yet). Read in full:
ticket.md, proposal.md, design.md, specs/source-read-limits/spec.md, tasks.md, workflow-state.md, skeptic-design-2.md and
the driver brief p2215.txt. Owner rulings checked in `.concertino/runs/HEL-2215/events.jsonl`: line 9
(`escalation.answered`, HEL-2215-1797926200818-784c85, `extend-design-gate`, answer_source human) and line 12
(HEL-2215-1797926604546-f01129, `deadline-60s`, answer_source human). Those are treated as decided. Pekko claims checked
against the pekko-http 1.1.0 / pekko-stream 1.1.3 sources at
`.concertino/scratch/HEL-2215/skeptic-design-2/pekko-src/`.

### What I verified (with evidence)

**Round-2 change requests**

| CR | Status | Evidence |
| -- | ------ | -------- |
| 1. Release that tracks the write | Resolved | D4 now re-issues a non-empty strict entity as `HttpEntity.Default` over 64 KiB slices with `watchTermination`. It cites `GraphStages.scala:141-144/:287-289`. It uses `mapRouteResultFuture` and places the directive inside the path/method match. Task 3.5 has the non-reading-client red spec against the `Source.single` variant. |
| 2. Backstop for a response that is never rendered | Resolved | D4 schedules `close()` at the effective request timeout + 60 s from unit open. Specs cover a client that disconnects early and a route that outlives the request timeout. |
| 3. Kind-aware unit | Resolved for the five named routes | The unit is lazy and is opened at the first REST inference. SQL/CSV/BigQuery/dataset branches take no claim. The spec has a "SQL refresh while the pool is momentarily full" scenario. |
| 4. Non-reading-client bound | Resolved by owner ruling | D4a: 4 open units per user. D4b: 60 s send deadline, 80 s max per charge. |
| 5. Proposal wording | Resolved | Capabilities and Impact now say "written / connection ends / 60 s send deadline / 80 s backstop". |
| Notes | Mostly resolved | REST-specific `CreateSourceEnvelope` entry (D3), the config-edit `fetchError` scenario, and zero-length kept Strict are all in. Not added: D2 does not say the counting pass is covered by the parse reservation (non-blocking). |

**Pekko mechanism (D4/D4b): the claims hold**

- **`completionTimeout` fails the stream on a timer, whatever the backpressure.** `Timers.scala:82-97`: `Completion` schedules
  its timer in `preStart` and `failStage`s on it. When it sits upstream of `watchTermination`, the watch sees
  `onUpstreamFailure`. The clock starts at materialisation, which means when the renderer takes the response, not when the
  route produced it. With HTTP/1.1 only (`HttpServer.scala:12`, no http2 settings in `application.conf`) and Pekko's default
  pipelining limit of 1, the two moments are effectively the same.
- **A failed entity stream aborts the connection.**
  - `HttpResponseRendererFactory.scala:111-118`: the `SubSinkInlet` has no `onUpstreamFailure` override, so the default
    `failStage` fails the renderer.
  - `HttpServerBluePrint.scala:497-505` logs "Response stream ... failed ... Aborting connection." That ERROR log line holds
    only the timeout text and no field name.
- **The effective request timeout is readable.** `HttpServerBluePrint.scala:321` adds a `Timeout-Access` header, and
  `TimeoutDirectives.scala:36-37` reads it. `TimeoutAccess.timeout` is measured from the end of the request, so "from unit
  open + timeout + 60 s" is a safe upper bound.
- **The 80 s arithmetic is right for a rendered response.** The unit opens after the request starts, and a response is
  rendered only if it is produced before the request timeout. Open-to-production is therefore under 20 s, so the backstop
  (open + 80 s) always fires after the send deadline (production + 60 s).
- **A charge after the backstop closed the unit is refused, not leaked.** `RowsHold.grow` returns `false` when `closed`
  (`SourceRowsPool.scala`, `grow`), and `close()` is idempotent.
- **Per-user limit.** `PrincipalSlots.acquire(principal, Duration.Zero)` refuses at once without queueing
  (`DefaultReadPools.scala:131-142`).

**Caller and route coverage: the design's list is incomplete (blocking).**

Context says "REST inference callers, as of `a7a4c4c5d` (explicit list ...)". D3 says "every caller in the Context list
passes the route-owned hold ... a caller left on the fallback is a defect". D4 and the proposal's Impact wrap only "the
infer, refresh, create, config-edit and proposal-analyze route shells". The spec requirement covers "Every REST schema
inference (... source creation ...)". The live tree has more REST inferences, reached from routes the design never names:

- **`SourceService.createRest`.** It goes through `CreateSourceEnvelope.build` and the trait `inferSchema`. Its callers
  besides `POST /api/sources`:
  - `PipelineRootWrites.scala:70`: the inline REST root of `POST /api/pipelines` (via `PipelineCreateWrites`) and of
    `POST /api/pipelines/:id/roots`. Several roots can arrive in one request, and SQL roots can be among them
    (`createSql`, `:68`, which uses the waiting `sqlRowsClaim`).
  - `ProposalResolveOps.scala:80-90`: inline REST sources on pipeline proposal apply (`PipelineProposalRoutes.scala:50`),
    on the combined `POST /api/proposals/apply`, and on the assistant proposal apply. The response returns each created
    source's `DataSourceResponse`, including its schema (`ProposalResolveOps.scala:123`, `ProposalCreateOps.scala:62`).
    So the "response built from it" is sent to the client here too, once per inline root.
- **`SourceService.dryRunRestSchema` (`SourceService.scala:223-249`).** This is where the design's caller 4
  ("SourceService:243-244") actually lives. Context labels it "the implicit-base-URL / resolved-connector infer" and names
  no route. It is reached through `PipelineRootDryRun.rootSchema` (`PipelineRootDryRun.scala:50`) from:
  - `ProposalDryRunOps.scala:40/66`, the proposal dry run before apply. That request then runs `createRest` again for the
    same root.
  - `PatchSetPipelineResolvers.scala:149`: patch-set preview (`PatchSetRoutes.scala:48`) and apply.
  - The assistant's `propose_patch_set` tool (`AssistantToolExecutor` → `PatchSetPreviewService`, per
    `AssistantPatchSetGate.scala:5-8`). That runs inside the converse route, which has a 270 s `withRequestTimeout`
    (`AssistantConversationRoutes.scala:299`). D4's backstop rule ("request timeout + 60 s") would give 330 s there, which
    contradicts D4a's "No charge outlives 80 s" and the 80 s the owner ruled on.

Under the design as written these paths fall back to the driver-owned unit, which is released when the read ends. Their
column lists after the read, the DB upsert copies, and the responses (one per inline root, several roots per request,
four requests per user) are not charged. That is the exact gap the ticket's second Done-when item names. They are also
multi-root requests that mix REST and SQL roots: the D3 rules for one unit per request and zero-wait SQL were written only
for the analyze dry run. An executor who follows task 3.2 will find these callers, but then has to invent the unit scope,
the release point, the C3 handling and the refusal statuses for each route, and the converse route's timeout breaks the
owner-ruled 80 s bound. Those are design decisions, not implementation detail.

**Other checks (pass)**

- **D1 cap.**
  - The column sites are confirmed at `JsonFlattener.scala:135/:139/:142`; `addDistinct` is at `:126`.
  - `MaxJsonValues = 750000` is at `SourceReadLimits.scala:24`, and the opt-in scan is at `RestRequestIssuer.scala:176`.
    Every counted column needs a value, so the cap cannot bind an opt-in read.
  - Sleeper's 656,710 columns are under the cap.
- **File lengths.** `SourceReadLimits.scala` is 378 lines and `RestApiConnectorDriver.scala` 400. The split plan is stated.
- **`PrincipalSlots` exists** and supports a zero-wait refusal.
- **Scope.** No `ConnectorRoutes`, `AuthProtocol` or connector-types work is planned, no migration, and neither forbidden
  ticket id appears in the artifacts.

### Verdict: REFUTE

The round-2 items are resolved, and the Pekko mechanism D4/D4b relies on holds in pekko-http 1.1.0 / pekko-stream 1.1.3.
The plan still misses REST schema inference on several routes that create or dry-run REST sources. Some of them send the
schema back to the client, often several roots per request with SQL roots mixed in, and one runs under a 270 s request
timeout. The spec promises that "every REST schema inference" is charged until the response is written. The design
covers five routes, and the fallback it gives everything else releases when the read ends.

### Change Requests

1. **Complete the caller and route enumeration in design.md Context, and in proposal Impact.**
   - Re-derive it from `SourceService.createRest` and `SourceService.dryRunRestSchema` outward, not only from the driver
     methods.
   - At minimum add: `POST /api/pipelines` and `POST /api/pipelines/:id/roots` (`PipelineRootWrites.scala:70`); pipeline
     proposal apply, `POST /api/proposals/apply` and the assistant proposal apply (`ProposalResolveOps.scala:80-90`, plus
     the dry run at `ProposalDryRunOps.scala:40/66`); patch-set preview and apply (`PatchSetPipelineResolvers.scala:149`);
     and the assistant converse `propose_patch_set` preview.
   - Relabel caller 4 (`SourceService:243-244`) as `dryRunRestSchema` and name its routes.
2. **For each added route, decide in design.md:**
   - (a) whether it gets the `schemaHold` directive (it sends schema bytes, as proposal apply does) or a request-scoped unit
     closed when the handler's future completes (it sends no schema, as pipeline create returning ids may not).
   - (b) the one-unit-per-request and zero-wait-SQL rule (C3) for its multi-root requests, which mix inline REST and SQL
     roots. `createSql` and `dryRunSqlSchema` use the waiting `sqlRowsClaim` today.
   - (c) its refusal status or envelope.
3. **Reconcile the converse route with the 80 s bound.** Its effective request timeout is 270 s, so "request timeout + 60 s"
   gives 330 s there. Either:
   - cap the backstop at 80 s regardless of the route's timeout, and say what happens to a converse turn whose REST
     inference outlives it; or
   - state that the converse path does not hold past its read, and why that is safe.

   As written, D4 ("read from the effective setting") and D4a ("No charge outlives 80 s", owner-accepted) conflict.
4. **Add spec scenarios and task 3.5 specs** for at least one multi-root create-or-apply route: a REST root then a SQL root
   in one request, where the SQL root does not wait while the REST charge is held. Also add one asserting that the
   route-owned unit, not the driver fallback, is charged on each added route.

### Non-blocking notes

- **D4a names "`PerPrincipalSlots`".** That is the constant (`SourceReadLimits.scala:72`). The class is `PrincipalSlots`.
  Say that the schema limit is a new `PrincipalSlots` instance keyed by the calling user's id, not
  `DefaultReadPools.shared.slots`. That instance is keyed by the connector owner and gates reads, so reusing it would let 4
  held responses block the user's own reads for 80 s.
- **Start the unit's `ClaimBudget.request()` from request start (or cap it at the time remaining to the request timeout).**
  A unit opened late in a request with a fresh 10 s wait can pass the 20 s request timeout. The client would then get
  Pekko's generic timeout instead of the curated busy refusal.
- **Handle a `Timeout-Access` of `Duration.Inf`** (a route that disables its timeout) with a finite fallback for the
  backstop.
- **The send-deadline abort logs at ERROR** ("Response stream ... failed ... Aborting connection."). The 4.1 log-capture
  proof should include that line, and it holds no field name.
- **Say in D2 that the `classify` counting pass is covered by the parse reservation** (skeptic-design-2 note). It is still
  not stated.
