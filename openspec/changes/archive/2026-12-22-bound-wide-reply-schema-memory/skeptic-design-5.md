## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6 (the change dir is untracked; no code diff yet). Read in full: ticket.md,
proposal.md, design.md, specs/source-read-limits/spec.md, tasks.md, skeptic-design-4.md, the driver brief p2215.txt. The decisions
already taken (events.jsonl lines 9 `extend-design-gate` human, 12 `deadline-60s` human, 17 and 22 `extend-design-gate`
self-approved) were treated as decided; I judged only how the design implements them.

### What I verified (with evidence)

**Driver check 1: D3a table against the round-4 compiler output, line by line.**
Source: `grep -oE 'main/scala/...:line:col: ...'` over `probe-a-compile.txt`, `-L2` … `-L8` and the literal-`0` sites added in
`probe-a.diff` (the sites where the probe stopped threading, i.e. the terminals). L8 is `[success]`. Each terminal, with the round
it surfaced and the D3a row:

| Compiler terminal (file:line, method) | Round | D3a row | Match |
| -- | -- | -- | -- |
| `SourcePreviewRoutes:72` inferRest | L1 | 1 | yes |
| `SourcePreviewRoutes:114` refresh | L1 | 2 | yes |
| `SourceRoutes:72` createRest | L1 | 3 | yes |
| `SourceConfigEditRoutes:33` patch | L1 | 4 | yes |
| `PipelineRoutes:55` analyzeProposal | L2 | 7 | yes |
| `PipelineRoutes:103` addRoot | L5 | 9 | yes |
| `PipelineRoutes:41` create | L7 | 8 | yes |
| `PipelineProposalRoutes:41` validate | L5 | 10 | yes |
| `PipelineProposalRoutes:50` apply | L6 | 5 | yes |
| `CombinedProposalRoutes:42` validate | L6 | 11 | yes |
| `CombinedProposalRoutes:51` apply | L6 | 6 | yes |
| `PatchSetRoutes:51` **preview** (L6) / `PatchSetRoutes:42` **apply** (L7) | L6/L7 | 12 | **labels reversed**: the row reads "`:42` / `:51` — patch-set preview / apply". Live tree confirms `:42` is `patchSetApplyService.apply`, `:51` is `preview`. Clerical. |
| `RefinementService:143` preview | L6 | 13 | yes |
| `FirstRunDashboardService:141` apply | L6 | 14 | yes |
| `AssistantProposalOutcomeService:141` (L5), `:145` (L6), `:115` checkStale, `:170` apply (L7) | L5-L7 | 15 | yes |
| `AssistantToolExecutor:308` (L5), `:332`, `:365` (L6) | L5-L6 | 16 | yes |
| `PatchSetApplyForward:87` create | L7 | nested | yes |
| `ProposalCreateOps:22` create (compiler: `ProposalCreateOps.scala:22:14`) | L7 | nested, cited as `:34` | line off: the call is at `:22` (`.create(`), its `user` argument at `:33`. Clerical. Its roots are all `sourceId = Some(...)` (already resolved), so this nested create never infers. |

Every compiler terminal maps to a row, and every row is a compiler terminal. Two clerical citation errors (row 12's pairing, the
nested `:34`). Round-4 CR3 is resolved apart from those.

**D3c SQL sites, same method.** `git grep -n "sqlRowsClaim\|SqlRowsClaim"` over `backend/src/main/scala` at HEAD lists: `SourceService:112`
(createSql → `buildSql`), `:259` (dryRunSqlSchema), `PipelineProposalAnalyze:281` (claim taken, used at `:284`),
`SourceConfigEditService:117`, `SourceInferTestOps:17`, `SourceRefreshPreviewOps:41/:85`. The last four are single-source SQL
requests that never open a unit. `createSql` is reached from `SourceRoutes:51` (SQL-only), `PipelineRootWrites:68` and
`ProposalResolveOps:71`; `dryRunSqlSchema` from `PipelineRootDryRun:47`. D3c's three sites cover every SQL claim in a multi-root
request. Round-4 CR4 is resolved for SQL schema reads. **But D3c does not cover the other pool acquisition in those requests (next item).**

**NEW DEFECT: the apply routes run the pipeline inside the request, and that run makes a waiting pool claim while the unit holds the
write's charge.** Traced in the live tree:
- `PipelineProposalService.write` → `createPipeline` (`ProposalCreateOps`) → `finishPipeline` → `pipelineRunService.submit(pipelineId, isDry = false, user)`
  (`ProposalCreateOps.scala:90`), awaited before the response is built (`PipelineProposalApplyResponse.run`).
- `submit` → `PipelineRunExecutor.runPipeline` → `backend.execute` (`PipelineRunExecutor.scala:273-275`) with a `TruncationSink(ClaimBudget.request())`
  for a manual trigger (`:134`).
- `InProcessExecutionBackend.scala:57-65`: `engine.newRunHold(truncationSink.claimBudget, group = true)` then `hold.claim(engine.groupClaim(claims))`,
  a WAITING `pool.acquire(w, budget.remaining())` (`SourceRowsPool.scala:85-91`) on `SourceRowsPool.shared`; the REST root's rows are then
  charged on that run unit by `tryGrow` (`RestApiConnectorDriver.scala:286`, `RestRowEstimate.bytes(kept)`).
- D3b: "Only inferences whose schema the response carries (the write's `createRest`) are held to the response." The apply response's
  `sources: Vector[DataSourceResponse]` carries `inferredSchema` (`DataSourceResponses.scala:80/:95`), so the write's estimate is held
  when the run claims.

Consequences:
1. **C3 is false on rows 5, 6, 14 and 15** (proposal apply, combined apply, first-run apply, assistant apply via `pipelines.write`/`combined.write`).
   tasks.md C3 says "every later acquisition ... is non-waiting", D3 says "HEL-1987 C1 holds — no acquisition waits while the request
   holds pool capacity". The run's group claim is a later, waiting acquisition made while the request holds its up-front claim plus
   the createRest estimate. Two concurrent applies each holding a large estimate each wait up to the 10 s budget on capacity the
   other holds: the wait chain HEL-1987 C1 exists to forbid (bounded by the budget, so busy rather than a hang, but it is the stated
   invariant the design claims to keep). D3c addresses only SQL schema reads; the run is not mentioned anywhere in the design.
2. **The D3b promise is not reachable as sized.** For a Sleeper-sized inline root, the request holds the schema estimate (> half the pool
   by D3b's own premise) while the run re-reads the same reply and charges its rows to the same pool. If schema estimate + the run's
   claim/growth for that root exceeds 352 MB, the run is refused busy and `finishPipeline` rolls everything back (`rollbackAll`), on an
   empty pool, every attempt: the same failure round-4 CR1 targeted, moved one phase later. C4 / task 1.2 measure "one copy of each
   root's estimate", which omits the run's rows. C1's task 1.3 measures the run alone, not beside a held schema charge.

**Driver check 2: the D3b spec.** The plan specifies it (design D3b "Spec", spec scenario "A proposal apply with a large inline REST
root", task 3.5). Can it fail against the double-charge variant? Yes, as written: with an injected pool and an estimate above half of it,
holding the dry-run charge to the end makes the createRest charge not fit, so the apply is refused busy and the test goes red. Is it
sufficient? **No**:
- It never says which pool the in-request run claims from. `EnginePreReadOps.rowsPool` has its own override seam (`:113`); if the spec
  injects the small pool only into the schema unit, the run claims from the real 352 MB pool and the spec passes regardless of whether
  schema charge + run rows fit together. The spec must inject the same pool into the run engine, or it proves nothing about the
  real apply.
- It covers proposal apply only. Combined apply, patch-set apply (`resolveChecked` then `PatchSetApplyForward` create) and the assistant
  patch apply (`checkStale` + `resolveChecked` + forward create: three inferences) each have their own phase-release wiring; one spec does
  not catch a missed release on the others. The assistant patch apply is the 3x case and the most likely to be missed.
- No end-to-end Sleeper apply: 4.2's Sleeper before/after is the infer path only. Nothing shows the real Sleeper root applied through
  `POST /api/pipelines/apply-proposal` (dry run, create, run) on the 1,536 MB model.

**Round-4 CRs.**

| Round-4 CR | Status |
| -- | -- |
| 1. Double charge (D3b) | Rule resolved for the inference phases. Incomplete: the in-request run is a further consumer of the same root on the same pool (above). |
| 2. Chunked response (D4c) | Resolved. Live `PipelineProposalRoutes:51` and `CombinedProposalRoutes:52` call `RunResponseMarshalling.chunkedJson`. D4c keeps the framing, wraps the chunk stream with `completionTimeout` and `watchTermination`, never `toStrict`, and has a spec. |
| 3. Route table | Resolved apart from the two clerical citations above. |
| 4. SQL C3 compile-checked (D3c) | Resolved for SQL schema reads. Not for the pipeline run's group claim (above). |

**Other checks.** Proposal: no migration, no `ConnectorRoutes`/`AuthProtocol`/connector-types work. Neither forbidden ticket id
appears in the artifacts. D4/D4a/D4b implement the owner's rulings (60 s total deadline, 4 open units per user, slow create
dropped after save, response shape unchanged) as recorded. I ran no new compile probe: the round-4 output plus the live tree at the
same SHA settled every line, and the new defect is in code the compiler probe does not reach (no signature change there).

### Verdict: REFUTE

The compiler-checked route table and the SQL wiring are now right, apart from two citation slips. One design defect remains, on the four
apply routes: they run the pipeline inside the request, after the write's charge is taken and while it is held. That run takes a
waiting group claim on the same pool, which breaks C3 as stated. Its rows sit beside the held schema charge, and C4 does not count
them. So the D3b "Sleeper-sized apply succeeds" promise has not been shown to be reachable, and the D3b spec as planned cannot detect that.

### Change Requests

1. **Account for the in-request pipeline run on the apply routes** (design D3/D3b/D3c, tasks C3/C4, 1.2, 3.2a, 3.5; rows 5, 6, 14, 15).
   The run is `ProposalCreateOps.finishPipeline` → `PipelineRunService.submit` → `InProcessExecutionBackend:65` `hold.claim(...)` (waiting, `ClaimBudget.request()`).
   State what the run does while the write's estimate is held. Pick one option and specify it:
   - (a) The run's group claim comes through the request's unit. It is zero-wait (`ClaimBudget.perClaim(Duration.Zero)` or equivalent)
     once the unit holds capacity, as D3c does for SQL. Accept and state that a root whose estimate plus run rows exceeds free capacity
     is refused busy and rolled back.
   - (b) Release the write's schema charge before the run starts, and re-charge without waiting when the response is produced.
   - (c) Another ordering that keeps C3 literally true.

   Whichever is chosen, if the outcome means a Sleeper-sized inline apply cannot succeed, that is an owner decision. Raise it as an
   escalation, not as a measured stop point.
2. **Extend C4 and task 1.2 to the real worst per-request sum on an apply.** Measure one held copy of the root's schema estimate PLUS
   the run's claim and rows for the same root (Sleeper, via `restClaimBytes(rowCap)` and its `RestRowEstimate` growth). Stop if that
   exceeds the pool.
3. **Make the D3b spec able to fail for the right reason, and widen it.**
   - Inject the same small pool into the schema unit AND the run engine (`EnginePreReadOps.rowsPoolOverride`), so the run competes
     with the held charge. Keep the red against the hold-to-the-end variant. Add a red against a variant whose run claim waits while
     the unit holds capacity (C3).
   - Add the same phase-release spec for patch-set apply and the assistant patch apply (3 inferences).
   - Add one Sleeper apply (real file, `POST /api/pipelines/apply-proposal`) to 4.2 or 4.3, so the claim is shown on the 1,536 MB model.
4. **Clerical (D3a):**
   - Row 12 should read `PatchSetRoutes:42` / `:51` = apply / preview (or swap the line numbers).
   - The nested row's `ProposalCreateOps:34` should be the compiler's `:22` (note that its roots are pre-resolved and never infer).

### Non-blocking notes

- Round-4's probe-B note still stands. If the REST-specific driver methods take the hold as a required parameter, the driver-owned
  fallback is never reached by a REST caller, and D3's "a caller left on the fallback is a defect" becomes a compile error instead
  of a per-caller spec.
- `POST /api/pipelines` (row 8) and `/api/pipelines/:id/roots` (row 9): confirm during 3.2 whether `PipelineCreateWrites` triggers a
  run or auto-run in-request. I did not find a `submit(` in `PipelineCreateWrites`/`PipelineRootWrites`. If something triggers one,
  CR1 applies there too.
