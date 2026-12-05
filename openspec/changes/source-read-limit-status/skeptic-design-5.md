## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at `6240a6653fe36b89fd2c6c1997906a909c322ebd` (worktree HEAD). The change dir is untracked and there is no code diff yet.
Spawn guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/source-read-limit-status/HEL-1964`.
I formed my view from the code first and only then read round 4. `openspec validate source-read-limit-status --strict` reports the change as valid.

### What I verified (with evidence)

**Route coverage**
- I grepped every caller that maps an engine failure:
  - `executionFailureError(` has exactly three callers: `PipelineRunPreview:214` and `:305`, and `PipelineRunTerminalWrites:129`.
  - `loadRowsWithStats(` has one caller outside the engine: `SourceSampleService:128`.
- I grepped every connector-read caller in `services/`:
  - `SourceInferTestOps` (`:17,39`, plus the ephemeral path at `:51`)
  - `SourceRefreshPreviewOps` (`refreshSql/refreshRest/previewSql/previewRest`)
  - `PipelineProposalAnalyze:284,321,328`
  - `CreateSourceEnvelope` and `SourceService.dryRun*Schema` (`:235-253`). Both turn a `Left` into `fetchError`, which is the kept shape.
- Every route that fails on a read is in the design table, the spec route list, D9a and task 1.4. All of them complete through `ServiceResponse.run`:
  - `DataSourcePreviewRoutes:82` (sample)
  - `SourcePreviewRoutes:59,66,103`
  - `PipelineRoutes:51`
  - `PipelineRunSubmitRoutes:28`
  - `HookRoutes:33`
  - `PipelineProposalRoutes:50`
  - `CombinedProposalRoutes:51`
- So the D4 `completeError` arm reaches all of them. The routes that call `statusCodeFor` directly (Ask, Refinement, Authoring, Panel) never read a source.
- `POST /api/data-sources/infer` is a CSV multipart route, and `/api/data-sources/:id/preview` answers 400 for REST/SQL (`DataSourcePreviewOps:23-24`). Neither is a HEL-1012 limit route, which matches the design.
- The real run answers synchronously. `StepConfigInvalidRoutesSpec:282-286` already pins a 422 from `POST /pipelines/:id/run`.

**Kept-shape exclusions match the code, and the three artifacts agree**
- These keep their shape: `dryRunRestSchema`/`dryRunSqlSchema` (`fetchError`), `CreateSourceEnvelope`, and the connection test.
- Proposal Non-goals, the spec's kept-shape sentence (it now names the patch-set resolver, as round 4's note asked) and the design paragraph list the same set. That set includes the `201` blocked inline root on both apply routes.

**Body over the limit, checked against the pekko-http in use**
- `build.sbt:271` pins pekko-http 1.1.0. I read the source jar directly:
  - `HttpEntity.toStrict` (declared Content-Length) raises `EntityStreamException(new ErrorInfo("Request too large", ...))`.
  - `impl/util/package.scala` `ToStrict.onPush` (streamed bytes) raises the same.
- So D6's match on `info.summary == "Request too large"` is correct for both the Content-Length case and the chunked case.
- `RestRequestIssuer:130` is the only REST `toStrict`, and its `.recover` (`:139-143`) is where today's bare "Request failed" comes from. `limit` is in scope there.
- The connection test's `countWithinLimit` is recovered at `:197-202`. D6 replaces it there with a typed exception.

**Every promised refusal is classified**
- `maxRequests` is an unprefixed `Left` at `RestPagedFetch:99`. D7 gives it a prefix in `isLimitError`.
- The stored `maxResponseBytes` gets a prefix through D6a, and the body limit through D6.
- Busy refusals are detected on the raw error (`isBusyError`, which strips the page prefix) at `EngineSourceLoadOps:163`, the only engine `Left` -> exception site for REST.
- SQL limits reach `Left` verbatim through `SqlConnectorDriver.failureMessage:225-240`. The deadline maps to "SQL execution failed", which matches the non-goal.

**HEL-1943 files are untouched**
- No planned edit touches `ReadOnlySqlGuard`, `ReadOnlySqlLexer`, `SqlReadOnlyTxn`, `SqlConnectionProbe` or `SqlConnectorDriver`.
- The single-argument construction at `SqlConnectorDriver:294` still compiles, because the new `busy` parameter has a default.
- SQL infer goes through `execute`, which sets `maxResultBuffer` (`:90-99`) and runs with `maxRows = 100` (`:326-332`). The over-buffer query of `SqlSourceReadLimitEngineSpec:42` therefore reaches `inferSql` without a stub.

**Every route test is red before implementation (D9a)**
- I traced each named refusal against today's code:
  - **Sample:** a limit is 502 at `SourceSampleService:148-150`, and the curated `IllegalArgumentException` is also 502 at `:151-153`. Body limit, `maxRequests` and busy are all red.
  - **Preview, refresh, REST/SQL infer, analyze-proposal:** these are 502 `BadGateway` today, so red.
  - **Dry run, Output preview, run, hook, both apply routes:** a body over the limit or `maxRequests` is a plain `IllegalArgumentException` from `EngineSourceLoadOps:163`. On a primary root, `executionFailureError` collapses it to "Pipeline execution failed", so these are red by message.
  - **Draft-save busy:** today it is `SourceReadLimitException` -> 422 -> `run.code` 422. Red.
- The step preview secondary case is red only through the naming. A secondary read runs inside the step's evaluation, so `StepExecutionException.from` (`PipelineEngineTypes:43`) already wraps the uncurated `maxRequests` `IllegalArgumentException`, and the step preview answers 422 today with "...(join): Pagination did not finish within maxRequests...".
  - After the change, the same refusal becomes "...(join): Source \"x\": Pagination...", because `forSource` names it once it is a limit.
  - The test is red only if it asserts the exact message. D9 says "status + exact message", so it is sound, but see note 1.
- **Busy setup is deterministic:**
  - `RestApiConnectorDriver:60` takes `defaultReadPools`, and `ApiRoutes` takes the connector.
  - `DefaultReadRunLimitsSpec:25-34`'s scripted `PrincipalSlots` refuses at once (`p.success(false)`), with no timing race.

**Clients**
- No frontend or helio-mcp code branches on 502/422/503 for these routes.
  - `firstRunErrors.ts:34` is CSV first-run.
  - `betaRequest.ts` is unrelated.
  - The helio-mcp hits are tool docs about step validation, ask, or OAuth.

**Prior rounds**
- Round 4 CR1 (name the refusal per route, so each route test is red, and label guards) is addressed in substance by D9a.
- Task 1.4 defers to D9a. A stored `rowCap` is named as a guard case.

### Verdict: CONFIRM

The design is sound and implementable.
- The route set is complete against the code, and the exclusions are true and consistent.
- The pekko size-failure match is correct for 1.1.0.
- Every promised refusal is classified.
- No HEL-1943 file is edited.
- Each named route test is red today on its stated refusal, with a deterministic setup.

### Non-blocking notes

1. Step-preview secondary `maxRequests`, and any secondary case: the status is 422 both before and after. Red and mutation-failability rest entirely on the exact message (the `Source "x": ` naming). The executor must assert the full string, not `include("Pagination did not finish")`, and should record the "drop `MaxRequestsPrefix` from `isLimitError`" mutation against this test specifically in `mutations.txt`.
2. Several mapping sites share a route with a tested branch but have no route test of their own:
   - `previewSql`, `refreshSql`
   - the bare-url REST infer path (`SourceInferTestOps:51`)
   - the SQL and bare-url sites in `PipelineProposalAnalyze` (`:284,328`)

   A revert of only one of them to `BadGateway` would stay green. The per-route AC is still met. A cheap unit-level check of `connectorFailure` usage, or the SQL over-buffer query on preview and refresh too, would close it.
3. D9 mentions `Retry-After` "for one busy case", while D9a asserts it on the real run. Asserting the header on the sample busy case as well costs one line, and it is the only non-run route whose 503 comes through `fromThrowable`.
4. No mtime-ordering evidence was used, so there is no gate defect to record.
