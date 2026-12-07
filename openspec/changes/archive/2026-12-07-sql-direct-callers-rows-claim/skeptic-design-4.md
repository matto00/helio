## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed tree: HEAD b4a3078c8666154c50134919db716203d273638a (main plus the untracked change dir). Cwd guard: READY.

### What I verified (with evidence)

**Round 3 CR1 (discriminator): resolved.** I re-derived the `sqlResolveHost` count for each path from the code.
`ContentSourceEgressOps.checkEgressHost:124-145` always reaches `checkResolvedHost`, which calls `resolveHost(host)`
once (`:101`), so every `checkConfigEgress` is exactly one resolve.

| Path | Resolves before the read | Evidence | Design says |
|---|---|---|---|
| Refresh, preview | 0 | `SourceRefreshPreviewOps:39,81` go straight to the driver | 0 |
| SQL infer | 0 | `SourceInferTestOps:14-17`: shape and guard only | 0 |
| `analyze-proposal` | 0 | `PipelineProposalAnalyze:271-283`: shape and guard only | 0 |
| `POST /api/sources` | 1 | `createSql` → `validateSqlCreate` (`SourceService:87-91`) | 1 |
| Config edit | 1 | `SourceConfigEditService.plan:66`, once; re-read only when `query` changed (`:67`, `reinfer:112-116`) | 1 |
| Proposal validate | 1 per inline root | `validate` → `dryRun(chargeFetches = true)` → `dryRunSqlSchema:248` | 1 |
| Proposal apply | 2 per inline root | `dryRun(chargeFetches = false)` → `dryRunSqlSchema`, then `resolveAllRoots` → `createSql`; the fetch failure goes to `recordUnrunnable` with no engine run (`ProposalCreateOps:70-86`) | 1 + 1 |
| Patch-set preview | 1 per inline root | `chargeFetches = true`, so `rootSchemas()` runs once on either preflight branch (`PatchSetPipelineResolvers:143-168`) | 1 |
| `POST /api/pipelines` | 1 | `PipelineRootWrites:68` → `createSql`; no root dry run in `PipelineService` (grep) | 1 |

After that point, a connection attempt adds resolves:

- `connect:160` adds one.
- The pooled path adds one in `SqlPooledAccess.withConnection:40`, plus one more in `registry.opener` → `connect` when no idle connection exists.

The exact-equality assertion therefore goes red under both named mutations on every route spec:

- With no claim, the read connects.
- With the claim taken on `shared`, the claim is granted and the read connects.

**Round 3 CR2 (guard): substantially resolved.**

- D6 now names the match rule and the full allowed set: rows 1-7, row 8 `ConnectionTest.run` and `EngineSourceLoadOps` `fetchPooled`.
- It excludes the `validateConfigShape` and `checkConfigEgress` sites.
- It drops row 9 from the main-tree scan and records a red under one added call.
- I re-grepped every `SqlConnectorDriver` reference in `backend/src/main/scala`. The code-call sites match that set exactly:
  - `SourceRefreshPreviewOps:39,81`
  - `SourceInferTestOps:17,60`
  - `PipelineProposalAnalyze:283`
  - `SourceService:106,251`
  - `SourceConfigEditService:115`
  - `EngineSourceLoadOps:123`

  Two residual precision issues remain; see notes 1 and 2.

**Round 3 CR3 (spec delta): resolved.**

- The ADDED requirement carries two residual bullets. They name the two existing requirements they narrow, by their exact titles in `openspec/specs/source-read-limits/spec.md:359` and `:431`:
  - the per-read budget, which breaks the request-timeout clause at `:442`;
  - the inline-root shapes, which differ from "busy refusal on every route" at `:450-451` and from the `fetchError` text at `:376-382`.
- The concrete scenarios replace "keep their shapes":
  - validate: a silent `200`, or the `fieldMapping` `400`;
  - apply: `201` blocked;
  - `POST /api/pipelines`: empty schema, no message.
- D4 states that AC3's `503` is met for rows 1-4 and why rows 5-7 differ.
- I checked the shapes against the code. `PipelineRootWrites:68` keeps only the id, and `ProposalCreateOps:70-86` builds the blocked run.

**D1 complete.**

- Every SQL-reading `SourceService` method's callers:
  - `SourcePreviewRoutes:59,84,103,108`
  - `SourceRoutes:41`
  - `ProposalResolveOps:71`
  - `PipelineRootWrites:68`
  - `PipelineRootDryRun:47`
  - `AssistantToolExecutor:215` (`testSql`, now listed in row 8)
  - `ApiRoutesTree:226` (`configEdit`)
- There is exactly one `new SourceService` (`ApiRoutesPipelineWiring:119`), so the D2 seam reaches rows 1-7.
- `SqlConnectorDriver.fetch` has no production caller. Its only callers are 3 test specs.

**HEL-1987 C1 intact.** `runGuarded:213-236` stays the only waiting acquisition: it claims before `withConn` while the unit holds nothing, and closes its own unit in `transform`. D2 changes only where `own`'s pool and budget come from. The budget is still created when the read starts.

**Seam primitives exist.** `ClaimBudget.requestDeadline(wait, clock)` is at `SourceRowsPool.scala:24`, and `RowsHold(pool, budget)` at `:65`.

**File size.** `SqlConnectorDriver.scala` is 391 lines and will pass about 400 with the new parameter. Task 2.3 already requires the split.

### Verdict: CONFIRM

### Non-blocking notes

1. **The guard must ignore comments, not widen its allowed set.** A plain text regex for the D6 match rule also hits these comments and scaladoc on the clean tree:
   - `SqlConnectorDriver.scala:33` (`SqlConnectorDriver.execute`)
   - `SourceService.scala:26` (`execute`)
   - `InProcessPipelineEngine.scala:111` (`fetch`)
   - `InProcessPipelineEngine.scala:130` (`inferSchema`)
   - `PipelineRowJson.scala:81` (`fetch`)

   It would be red on green. The executor should strip `//` and `/* */` comments before matching. It must not add these files to the allowed set, because that would quietly admit a future real call in the engine.
2. **Compare counts, not a set.** The guard compares a (file, entry) set, so a second `inferSchema` call added in `SourceService` (already an allowed pair) would stay green. Compare per-pair counts instead. Then record the "one added call" red in an already-allowed file as well as a new file.
3. **"+1 per read" is imprecise for the pooled paths.** D6 says a connection attempt adds +1 per read. On the pooled refresh and preview paths it adds +2 when no idle connection exists: `withConnection:40` plus `connect` via `registry.opener`. Exact equality is red either way, but the per-spec red record should show the real delta.
4. **The real-bound spec needs the C1 discriminator.** Under the no-claim mutation, task 1.4 against a reachable DB would still answer `503` at the first row charge, so status alone cannot prove the claim. Standing C1 already requires the discriminator, but task 1.4 does not repeat it.
5. **Name a mutation for the connection-test guard.** "Connection test unaffected by a full pool" has no named mutation, for example routing `testConnection` through a claim. A guard should be shown failable.
6. **Use a `query` change in the config-edit spec.** Only a changed `query` triggers the re-read (`SourceConfigEditService:67`). A spec that edits `rowCap` alone would never reach the read.
