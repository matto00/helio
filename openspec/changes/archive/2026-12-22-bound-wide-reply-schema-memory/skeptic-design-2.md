## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6. The change dir is untracked, so there is no code diff yet. I read
ticket.md, proposal.md, design.md, tasks.md, specs/source-read-limits/spec.md, skeptic-design-1.md, workflow-state.md and the
driver brief p2215.txt in full, and checked them against the live code. For the Pekko claims I read the library sources this
repo resolves: pekko-http 1.1.0 and pekko-stream 1.1.3 (`backend/build.sbt:259-262`). I extracted the sources jars from the
local coursier cache into `/home/matt/Development/helio/.concertino/scratch/HEL-2215/skeptic-design-2/pekko-src/`.

### What I verified (with evidence)

**Round-1 change requests**

| CR | Status | Evidence |
| -- | ------ | -------- |
| 1. Counter definition | Resolved | D1 and task 2.2 count at the `hashes.add` column sites. I confirmed those sites at `JsonFlattener.scala:135/:139/:142`, and confirmed that `addDistinct` sits at `:126`. `columnNameChars` includes top-level names, and the Context line about 10,848,794 is corrected. |
| 2. Peak, not retained size | Resolved | D2, standing constraint C2 and task 1.2 cover the transient structures of `fieldsOver`, the spray AST and each caller's extra copies. The -Xmx1536m stop point is in task 4.3 and C1. |
| 3. Hold until the bytes are released | **Not resolved** | Option (a) was chosen, but the mechanism D4 names releases on handoff, not on write. It also never releases for a response Pekko drops. See CR1 and CR2 below. |
| 4. Caller list, trait method, wording | Resolved, one gap | Config edit is added, the explicit list replaces the grep, the trait fallback is stated, and the SqlRowsClaim wording is fixed. Gap: the design does not say how the hold reaches the generic trait call in `CreateSourceEnvelope.build` (see the notes). |
| 5. Dry run with several roots | Resolved for the dry run | It has one unit and SQL roots get a zero-wait claim. The same rule is missing on the other routes (CR3). |
| 6. Create and config-edit status | Resolved | D5 keeps the envelope behaviour. The spec has "Busy on create" but no config-edit scenario (see the notes). |

**Claim: the `HttpEntity.Default(..., Source.single(bytes).watchTermination()(...))` re-issue signals on write. FALSE.**

- **When the signal fires.** `SingleSource.onPull` does `push(out, elem); completeStage()` (pekko-stream
  `impl/fusing/GraphStages.scala:287-289`). `TerminationWatcher.onUpstreamFinish` completes its future with `Done` at once
  (`GraphStages.scala:141-144`). The watch therefore fires when the HTTP renderer **pulls** the single element, which is its
  first demand. That is before the bytes reach the socket.
- **What happens to the bytes.** The one ByteString, the whole response, then sits in the renderer and TCP write path until a
  slow or non-reading client drains it. The pool is already released by then. This is exactly the round-1 CR3 hazard.
- **Status, content type and length.** Re-issuing as `Default` does keep the status, content type and Content-Length, and the
  rendering path has a `case HttpEntity.Default(_, contentLength, data)` branch (`HttpResponseRendererFactory.scala:293`).
  I found no `mapResponse`, `mapResponseEntity`, `encodeResponse` or `mapRouteResult` in `backend/src/main/scala/com/helio/api`
  (`git grep`, zero hits), so nothing downstream re-strictifies the entity. That part of the claim holds. Note that `Default`
  requires a length above 0.

**Claim: termination is signalled on failure and on connection drop. FALSE for a response Pekko never renders.**

- **The request-timeout path.** On a request timeout, `RequestTimeoutSupport` emits the timeout response and calls
  `completeStage()` (`HttpServerBluePrint.scala:307-310`).
- **The handler stage.** `bind(route)` (helio `newServerAt(...).bind(routes)`) runs the handler through
  `Flow[HttpRequest].mapAsync(...)(handler)` (`Http.scala:374`). A response that completes after the connection is gone is
  dropped, and its entity is never materialised.
- **No discard.** I found no `discardEntityBytes` for a response anywhere in the server engine. The only discard is of the
  request entity, in `ServerTerminator.scala:327`.
- **The result.** A `Default` entity's `watchTermination` never runs, so the unit is **never closed**. Two paths reach this:
  - a client that disconnects before the response is produced. This is the spec's own "abandoned request".
  - a route that passes the 20 s `request-timeout`. It stays at Pekko's default in `application.conf:13`. A signed-in user
    can reach it with an upstream they make slow: a 10 s up-front claim wait, then the REST read.
- **Why it matters.** Each occurrence permanently removes its estimate from the instance-wide 352 MB rows pool. Repeated, it
  leaves every source run, preview and SQL infer on the instance busy until restart. That is worse than today's failure mode.

**Claim: Pekko's idle timeout ends a client that never reads. PLAUSIBLE, but the bound is 300 s, not 60 s.**

- This repo sets `idle-timeout = 300 s` (`application.conf:15`, HEL-2038). Pekko's default of 60 s is in `reference.conf:35`.
  The design never states the number.
- After its read ends, a user's held responses are not bounded per principal: the 4 read slots are released when the read
  completes. So one user with a non-reading client can hold pool capacity for up to 300 s per response, renewed at the
  per-user rate limit, and refuse every other tenant's rows reads instance-wide. The Risks bullet presents this as acceptable
  ("others are refused busy rather than the heap filling"). It is a cross-tenant availability trade-off that the design does
  not quantify. See CR4.

**Claim: `mapRouteResult` handles exceptions and rejections. Only partly.**

- `mapRouteResult(f)` is `inner(())(ctx).fast.map(f)` (`BasicDirectives.scala:79-80`). It never sees a synchronous throw or a
  failed future, so "an exception or a failed future: the unit is closed at once" (D4) needs `mapRouteResultFuture`
  (`:66`, which converts throws to failed futures) or a `recover`.
- Rejections are seen. However, a directive that sits outside the path or method match takes the up-front claim, which can
  wait up to 10 s, for a request that is then rejected. See CR1(d).

**Claim: a zero-wait SQL claim budget is expressible with the existing ClaimBudget. TRUE.**

- `ClaimBudget.perClaim(Duration.Zero)` or `requestDeadline(Duration.Zero)` both give `remaining() == 0`.
- `WeightedReadPool.acquire` grants at once if the claim fits and is not behind an aged waiter. Otherwise, with
  `maxWait <= Duration.Zero`, it refuses at once without queueing (`DefaultReadPools.scala:45-62`).
- `SqlRowsClaim(pool, budget: () => ClaimBudget)` is passed per call. `PipelineProposalAnalyze.scala:282` already passes one
  to `SqlConnectorDriver.inferSchema`, so no trait change is needed.

**Claim: the trait override fallback (a unit the driver owns) is reasonable. TRUE, with one caveat.**

- The fallback is sound as a safety net.
- Caveat: if the fallback is reached while the route's unit holds capacity, its waiting 10 s claim breaks C3. The planned
  "spec per caller asserts the route-owned hold is charged" is the right guard.
- "BigQuery shares the trait" is irrelevant to a fallback inside `RestApiConnectorDriver`'s override. This is harmless.

**New gap: the route-level unit also wraps the routes' SQL paths.**

- `SourceRefreshPreviewOps.refresh` sends a SQL source to `refreshSql` (`:26`, `:40-41`, with `claim = sqlRowsClaim`, which
  waits 10 s).
- `SourceConfigEditService.reinfer` sends one to `CreateSourceEnvelope.buildSql(..., sqlRowsClaim)` (`:116-117`).
- Create sends one to `buildSql` (SourceService:322).
- D3 and D4 open the unit and its up-front claim per HTTP request in a route directive, before the kind is known. On these
  routes a SQL refresh, create or config edit then makes a **waiting** claim while the request holds pool capacity. That
  breaks the spec's own sentence "Any other rows-pool acquisition in the same request ... SHALL NOT wait", standing
  constraint C3 and HEL-1987 C1.
- The design gives the zero-wait rule only to the SQL roots of a dry run. It also says nothing about CSV or dataset refreshes,
  which would now take, and possibly wait for, an up-front claim they never use.

**Proposal contradicts D4.**

- proposal.md, Capabilities: "charged to the source rows pool until the response is built".
- proposal.md, Impact: "route shells that close the hold once the response is built".
- D4 and the spec say "until the response bytes have been written".

### Verdict: REFUTE

The rest of the revision is sound: the counter, the peak-measurement plan, the dry-run unit and the statuses. The one
mechanism that carries round-1 CR3 is wrong in a way the plan does not cover. As written, its release fires on handoff, so a
non-reading client still pins unaccounted response bytes. It also never fires for a response Pekko drops, so it leaks pool
capacity permanently. The route-level unit also creates a new waiting-while-holding path on the SQL branches of the same
routes.

### Change Requests

1. **D4: specify a release mechanism that tracks the write.**
   - (a) **Chunk the entity.** Re-issue the bytes as a chunked source with the same Content-Length, for example
     `Source.fromIterator` over fixed slices such as 64 KiB of the ByteString. Watch termination on that source, so that
     backpressure keeps the stream open until the last slice is pulled.
   - (b) **Cite the source facts.** Replace "Source.single(bytes).watchTermination" and state why a single element
     completes on handoff: `GraphStages.scala:287-289` and `:141-144` in pekko-stream 1.1.3.
   - (c) **Catch failures.** Use `mapRouteResultFuture` (or `mapRouteResultWith` plus `recover`), not `mapRouteResult`, so a
     thrown or failed inner route closes the unit.
   - (d) **Place the directive** inside the path and method match, so a request that will be rejected never takes the
     up-front claim.
   - (e) **Add a red spec** with a client that does not read and a response larger than the socket buffers. It must fail
     against the `Source.single` variant.
2. **Add a backstop for a response that is never rendered.**
   - **The defect.** A response that completes after the client disconnected, or after the 20 s request timeout, is dropped
     by Pekko without materialising its entity (`HttpServerBluePrint.scala:307-310`, `Http.scala:374`). The unit therefore
     never closes.
   - **What to specify.** Specify a release that does not depend on materialisation. For example, schedule `close()` at a
     stated bound from when the response is produced, with the bound tied to the request timeout plus `idle-timeout`. Close
     is already idempotent, so a backstop is safe.
   - **Specs.** Add one spec where the client disconnects before the response is produced, and one where the route outlives
     `request-timeout`. Each asserts the pool is back to full. Add both to task 3.5 and to the spec's "The charge is
     released" scenario.
3. **Make the unit's scope kind-aware, or give every other rows acquisition on these routes the zero-wait rule.**
   - **The routes.** Refresh, create and config edit, and `/api/sources/infer` if it also serves SQL, run SQL paths that
     claim with a waiting `sqlRowsClaim` (`SourceRefreshPreviewOps.scala:40-41`, `SourceConfigEditService.scala:117`,
     SourceService:322).
   - **Choose one:**
     - open the unit and take the up-front claim only once the request is known to run a REST inference, for example at the
       REST branch, with the hold threaded down from the route; or
     - pass every SQL read in a request that holds the unit a zero-wait `SqlRowsClaim`, and state the behaviour change: a
       SQL refresh or create that queued before is now refused busy at once.
   - **Also state** that CSV and dataset requests on these routes take no claim.
   - **Spec.** Add a scenario "a SQL refresh while the pool is momentarily full" with the chosen outcome.
4. **State the non-reading-client bound and decide the cross-tenant trade-off.**
   - **What to write in design.md.** Record that `idle-timeout` is 300 s here (`application.conf:15`). Record how many
     Sleeper-sized and flat-930k-sized held responses fill the 352 MB pool (from the task 1.2 estimate).
   - **Then choose one:**
     - add a per-principal bound on held schema bytes or held responses, so one user cannot hold the whole pool; or
     - raise the trade-off as an escalation. One user can refuse every tenant's rows reads for about 300 s at a time. That
       is an owner decision, as round 1 already framed it for option (b), and the design must not settle it.
5. **Align the proposal with D4.** Change "until the response is built" (Capabilities) and "close the hold once the response
   is built" (Impact) to the written-or-connection-ended or backstop semantics that CR1 and CR2 settle.

### Non-blocking notes

- `CreateSourceEnvelope.build` calls the generic `ConnectorDriver.inferSchema` (`CreateSourceEnvelope.scala:48`). Say how the
  route-owned hold reaches it, for example a REST-specific `buildRest` mirroring `buildSql`, so that create and config edit
  do not land on the driver-owned fallback.
- Add a config-edit `fetchError` scenario beside "Busy on create". Round-1 CR6 asked for one scenario per route.
- `HttpEntity.Default` requires `contentLength > 0`. Keep a zero-length entity Strict.
- The counting pass (`classify`'s `JLinkedHashMap` of `LevelEntry`s) runs before the estimate is charged. It runs inside
  `limited`/`withReads` (`RestApiConnectorDriver.scala:205`, `:212-218`), so the parse reservation covers it. Leave it as
  is, but say so in D2's list of what is and is not charged.
