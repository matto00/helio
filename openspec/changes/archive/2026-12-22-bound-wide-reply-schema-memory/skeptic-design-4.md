## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6. The change dir is untracked and there is no code diff yet.

I read these in full: ticket.md, proposal.md, design.md (D1-D6, including the new D3a), specs/source-read-limits/spec.md,
tasks.md, workflow-state.md, skeptic-design-3.md and the driver brief p2215.txt.

I checked the decisions already taken in `.concertino/runs/HEL-2215/events.jsonl`. I treated them as decided and did not re-argue them:
- line 9: `extend-design-gate`, from a human.
- line 12: `deadline-60s`, from a human.
- line 17: `extend-design-gate` for round 4, self-approved by the driver.

### What I verified (with evidence)

**Compiler probe (the main check requested).**
- **Setup.** I made a throwaway detached worktree at a7a4c4c5d (`.concertino/scratch/HEL-2215/skeptic-design-4/probe`) and removed it afterwards with `git worktree remove`. The backend compiled there without any untracked or env file. I copied none in.
- **Commands.** Every run was `nice -n 19 sbt -J-Xmx3g compile`, plus one `Test/compile`.
- **Saved output.** Raw output is in `.concertino/scratch/HEL-2215/skeptic-design-4/` (main checkout):
  - probe A: `probe-a-compile.txt`, then `probe-a-compile-L2.txt` … `probe-a-compile-L8.txt`, and `probe-a-testcompile.txt`
  - probe B: `probe-b-compile*.txt`
  - the probe edits as `probe-a.diff` and `probe-b.diff`.

*Probe A: a required parameter (`probeUnit: Int`, no default) on the six D3a entry points.* The six are:
- `SourceService.inferRest`
- `SourceService.refresh` (the refresh op)
- `SourceService.createRest`
- `SourceConfigEditService.patch` (the config-edit re-infer)
- `SourceService.dryRunRestSchema`
- `PipelineProposalAnalyze.analyzeProposal`, the only public method over its direct driver calls at `:321/:328`

At each round I threaded the parameter one level up, and passed a literal `0` only where a route or a converse tool owns the request. This continued until `compile` exited 0 (`probe-a-compile-L8.txt`: `[success]`). Because the build compiles with a required parameter on all six, every production path to them is accounted for. These are the terminals the compiler forced, with the D3a row each one falls in:

| Terminal (compiler-forced) | Route / owner | In D3a? |
| -- | -- | -- |
| `SourcePreviewRoutes:72` | `POST /api/sources/infer` | yes, response-held |
| `SourcePreviewRoutes:114` | `POST /api/sources/:id/refresh` | yes, response-held |
| `SourceRoutes:72` | `POST /api/sources` | yes, response-held |
| `SourceConfigEditRoutes:33` | config edit (PATCH) | yes, response-held |
| `PipelineRoutes:55` | pipeline proposal analyze | yes, work-scoped |
| `PipelineRoutes:41` (via `PipelineCreateWrites.create` → `checkedCreate` → `createWithInlineRoots` → `createRootSources` → `resolveOneRootSourceId`) | `POST /api/pipelines` | yes, work-scoped |
| `PipelineRoutes:103` | `POST /api/pipelines/:id/roots` | yes, work-scoped |
| `PipelineProposalRoutes:50` (`PipelineProposalService.apply` → `prewrite` (dry run) + `write` (`createRest`)) | `POST /api/pipelines/apply-proposal` | yes, response-held, **but its response is `HttpEntity.Chunked`** |
| `CombinedProposalRoutes:51` | `POST /api/proposals/apply` | yes, response-held, **also `HttpEntity.Chunked`** |
| `PatchSetRoutes:51` / `:42` | patch-set preview / apply | yes, work-scoped |
| **`PipelineProposalRoutes:41`** (`validate` → `ProposalDryRunOps.dryRun`) | **`POST /api/pipelines/validate-proposal`** | **no** |
| **`CombinedProposalRoutes:42`** (`CombinedProposalService.validate`) | **`POST /api/proposals/validate`** | **no** |
| **`RefinementService:143`** (`PatchSetPreviewService.preview`) | **`POST /api/refinements`** | **no** |
| **`FirstRunDashboardService:141`** (`PipelineProposalService.apply`) | **`/api/first-run/...`** (CSV roots in practice) | **no** |
| **`AssistantProposalOutcomeService:115/:141/:145/:170`** (`checkStale`, pipeline / combined `prewrite`+`write`, `patchSets.apply`) | **`POST /api/assistant-conversations/:id/proposals/:toolUseId/apply`**, its own HTTP route under Pekko's default 20 s timeout | D3a puts "assistant proposal apply" in the **tool-call-scoped converse** row. That is wrong. |
| `AssistantToolExecutor:308` (propose_pipeline), `:332` (combined validate), `:365` (propose_patch_set preview) | converse tool calls (270 s route) | D3a names only `propose_patch_set` and the apply. The other two converse tools are not named. |
| `PatchSetApplyForward:87`, `ProposalCreateOps:34` (`PipelineService.create` called inside another request) | internal, within patch-set apply / proposal write | not named; they must carry the enclosing request's unit, not open a new one |

*Probe B: a required parameter on the four `RestApiConnectorDriver` infer methods.* The four are:
- the trait `ConnectorDriver.inferSchema` and its REST/BigQuery overrides
- `inferSchemaForConnector`
- `inferSchemaForResolvedConnector`
- `inferSchemaEphemeral`

The compiler listed exactly these direct REST call sites: `SourceInferTestOps:39/:50`, `SourceRefreshPreviewOps:56`, `SourceService:243/:244`, `PipelineProposalAnalyze:321/:328`, and the generic `CreateSourceEnvelope:48`.

`CreateSourceEnvelope:48` is shared by `createRest`, config edit and BigQuery create (`SourceBigQueryOps:46`). Changing the trait also breaks `SqlConnectorDriver` (`probe-b-compile-L3.txt`, `:15`, `:344`).

Conclusions from probe B:
- **D3a's six service entry points are complete and correct at a7a4c4c5d.** Every direct driver call sits inside one of them.
- **The driver methods are a worse single choke point.** The trait is shared with BigQuery and SQL, and the generic envelope hides the REST case.
- **The driver could still be a useful second check.** The REST-specific driver methods (and the D3 REST `CreateSourceEnvelope` entry) could take the hold as a required parameter, with no trait fallback. A future caller then cannot bypass the six. D3's driver-owned fallback keeps that bypass open. This is a non-blocking note.

*Test/compile.* Main compiled, then Test/compile failed with 54 "not enough arguments" errors in specs (22 `apply`, 15 `create`, 6 `dryRunRestSchema`, 3 `createRest`, 3 `preview`, 3 `refresh`, 1 `addRoot`, 1 `validate`). This is expected test-fixture churn and not a design concern. The executor should plan for it.

**The double charge on apply paths (found while tracing the probe).**
- `PipelineProposalService.apply` runs `prewrite` and then `write`:
  - `prewrite` → `ProposalDryRunOps.dryRun(chargeFetches = false)` → `rootSchema` → `dryRunRestSchema`, a full REST inference of the inline root.
  - `write` → `resolveAllRoots` → `resolveRestSource` → `createRest`, the same root inferred again.
- `dryRun` returns `Unit`. Its root schemas are used only by `checkOutputs` and then dropped (`ProposalDryRunOps.scala:25-50`).
- Patch-set apply does the same. `resolveChecked` → `resolveAll` → `resolvePipelineCreate` → `rootSchema` is the dry run. `PatchSetApplyForward:87` → `pipelineService.create` → `createRest` infers again.
- The assistant patch apply adds a third pass: `checkStale` (`AssistantProposalOutcomeService:115`) runs `resolveChecked` before `patchSets.apply`.

D3 says "each root's estimate is charged without waiting and stays held until the response is sent". D3a holds a work-scoped unit until the handler completes, and a response-held unit until the write. So one inline REST root is charged 2× on pipeline apply, combined apply and patch-set apply, and 3× on the assistant patch apply, all in one request.

Proposal REST roots carry `maxResponseBytes` (`PipelineProposalProtocol.scala:70`, `:116`), so a Sleeper-sized inline root is reachable on these routes. The design's own Risks section says "Sleeper's peak is likely close to the 352 MB pool". Any root whose estimate is above about 176 MB (above about 117 MB for the assistant patch apply) is therefore refused busy on every attempt, with an empty pool. Retry is useless, even though the refusal tells the user to retry. That breaks two promises:
- the spec's "Inferences whose estimate fits SHALL infer exactly the schema they infer today";
- D1's "Sleeper ... must pass".

Stop point C1 does not catch it, because it compares one Sleeper estimate with the pool.

**Mechanism checks requested.**
- **Fixed 80 s cap, converse included.**
  - D4 fixes the backstop at 80 s (`SchemaUnitMaxSeconds`) from unit open, "independent of the route's own request timeout". That covers 270 s converse and routes with the timeout disabled.
  - Tool-call scope closes when the tool call completes, or by the 80 s mark counted from its opening.
  - The spec's "A long assistant turn" scenario pins it. The round-3 conflict (D4 read the effective timeout, giving 330 s) is resolved.
- **SQL does not wait while a REST charge is held.**
  - D3a: zero-wait `SqlRowsClaim` via `ClaimBudget.perClaim(Duration.Zero)`. The API exists (`SourceRowsPool.scala:27`, `perClaim(wait: FiniteDuration)`).
  - **Gap:** the six required parameters are REST entry points only. The SQL calls that must switch to zero-wait still read the service's own `sqlRowsClaim` field:
    - `createSql` (`PipelineRootWrites:68`, `ProposalResolveOps` `resolveSqlSource`)
    - `dryRunSqlSchema` (`PipelineRootDryRun:47`)
    - `PipelineProposalAnalyze:284`
  - Nothing compile-checks that they see the unit. A forgotten site silently waits, which breaks C3, and is caught only by a spec that happens to cover that route. See CR4.
- **Per-user `PrincipalSlots` keyed by the calling user.** D4a now says "a NEW `PrincipalSlots` instance (capacity the constant `PerPrincipalSlots = 4`) keyed by the calling user's id, separate from `DefaultReadPools.shared.slots`". This matches the code: `class PrincipalSlots(val slots: Int = SourceReadLimits.PerPrincipalSlots)` and `acquire(principal, maxWait)` (`DefaultReadPools.scala:125-142`). A zero wait refuses at once. Resolved.
- **Claim wait counted from request start.** D3a: "`min(10 s, time left before the request timeout minus 1 s)`, counted from the request's start". Resolved as a rule. The directive has to record the start itself, because Pekko exposes no request-start timestamp. That is an implementation detail and acceptable.

**Round-3 change requests.**

| Round-3 CR | Status |
| -- | -- |
| 1. Enumerate the caller and route list | Mostly. The six entry points are right (probe B). The route table misses validate-proposal, `/api/proposals/validate`, `/api/refinements` and first-run. It misplaces the assistant proposal apply route. |
| 2. Scope, C3 and refusal per route | Resolved as a rule (three scopes, keyed on whether the response carries the column list). It does not cover chunked responses (CR2), and C3 is not compile-checked on the SQL side (CR4). |
| 3. Converse vs 80 s | Resolved (fixed 80 s, tool-call scope). |
| 4. Multi-root and per-row specs | Resolved (task 3.5, spec scenarios). |
| Round-3 notes: `PrincipalSlots` instance, claim from request start, `Duration.Inf`, ERROR log in 4.1, parse reservation in D2 | All resolved. `Duration.Inf` no longer matters with a fixed 80 s. |

**Other checks.**
- D1 column sites are unchanged from round 3.
- No migration is planned. There is no `ConnectorRoutes`, `AuthProtocol` or connector-types work.
- Neither forbidden ticket id appears in the artifacts.

### Verdict: REFUTE

The six entry points and the compile-check approach are sound, and the compiler confirms they cover every REST inference. Three design defects remain, and the route table is wrong in places:
- A dry run's charge is kept through the write that follows it in the same request. Proposal, combined, patch-set and assistant apply therefore charge one root two or three times. A Sleeper-sized inline root is then refused busy on every attempt.
- Two response-held routes answer with a chunked entity, and D4 defines only the strict case.
- The zero-wait SQL rule (C3) has no compile check.

### Change Requests

1. **Stop double-charging a root inside one request (design.md D3/D3a, spec, tasks 1.2/3.4/3.5).**
   - **Problem.** A dry-run inference whose schema is not in the response holds its charge through the write that follows. That happens in apply's `prewrite` dry run (`ProposalDryRunOps.dryRun`), in patch-set apply's `resolveChecked`, and in the assistant apply's `checkStale`.
   - **Decide one of these.**
     - (a) The dry-run charge is released, without waiting, when that dry-run phase's future completes. It can be a sub-charge on the unit, released at most once. C3 is unaffected because release never waits.
     - (b) A root's estimate is charged once per request and reused by the later inference of the same root.
     - (c) The owner explicitly accepts that Sleeper-sized inline roots are refused on these apply routes.
   - **Add a scenario.** An apply with one inline REST root whose estimate is more than half the pool succeeds on an otherwise empty pool.
   - **Extend stop point C1 / task 1.2** to check the worst per-request sum, not only a single estimate.
2. **Define D4 for a chunked response.**
   - `POST /api/pipelines/apply-proposal` (`PipelineProposalRoutes:51`) and `POST /api/proposals/apply` (`CombinedProposalRoutes:52`) answer with `RunResponseMarshalling.chunkedJson`, which is `HttpEntity.Chunked` and has no Content-Length. D3a makes both routes response-held, but D4 only says how to re-issue a strict entity.
   - **Specify the chunked case.** Wrap the existing chunk stream's data with the same `completionTimeout` and `watchTermination`. Keep the chunked framing. Never call `toStrict`, which would undo HEL-1693's piece-at-a-time bound.
   - **Add a spec** that one of these routes keeps its charge until the last chunk is pulled.
3. **Correct the D3a route table to match the compiler** (all of these appear in `probe-a-compile-L5..L7.txt`):
   - Add `POST /api/pipelines/validate-proposal` (returns `{valid}`), `POST /api/proposals/validate`, `POST /api/refinements` (LLM call, then preview, so the unit opens late in the request) and the first-run route as work-scoped.
   - Move the assistant proposal apply out of the tool-call row. It is its own HTTP route, `POST /api/assistant-conversations/:id/proposals/:toolUseId/apply`, under the 20 s default, and its response is outcome links. Make it work-scoped.
   - Name all three converse tools: `propose_pipeline`, the combined proposal, and `propose_patch_set`.
   - State that `PipelineService.create` called inside patch-set apply (`PatchSetApplyForward:87`) and proposal write (`ProposalCreateOps:34`) takes the enclosing request's unit and opens no new one.
4. **Make the zero-wait SQL rule (C3) compile-checked too.**
   - The SQL call sites reached in a request that may hold a unit must receive the unit, or a claim derived from it: `createSql`, `dryRunSqlSchema`, and `PipelineProposalAnalyze`'s SQL branch at `:284`.
   - Do this through a required parameter, as D3a does for REST, so none can silently keep the waiting `sqlRowsClaim`. Add them to task 3.2.

### Non-blocking notes

- **Probe B.** Make the REST-specific inference methods require the hold, and drop or narrow the trait fallback so it is reached only by non-REST drivers. A future REST caller then cannot use the fallback that D3 calls "a defect".
- **Test churn.** Expect about 54 test call sites to change (`probe-a-testcompile.txt`). Budget them across files kept under 400 lines.
- **Combined validate.** `CombinedProposalService.validate` reaches the dry run through `validatePipelineAndPanels`. Its unit should be the route's unit, not a nested one.
