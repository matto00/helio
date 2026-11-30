## Skeptic Report — design gate (round 2, skeptic-design-1.md)

Reviewed at HEAD e9969629ae50210b261f3af1202f6ef19dc6a4d8 (planning artifacts untracked in the change dir).

Filename note: `next-report-number.sh` returned number 1. The round-1 report is no longer in the change dir: it lives only in the durable evidence store, at `.concertino/runs/HEL-1900/evidence/openspec/changes/proposal-rest-pagination-carryover/skeptic-design-1.md`. So this round-2 report has the same filename as the round-1 report. `persist-evidence.sh --no-clobber` is expected to refuse it. That is a numbering defect in the tooling, not in this change.

### What I verified (with evidence)

**Round-1 change requests: all addressed.**

- **CR1 (assistant leg harness): addressed.**
  - tasks 1.3(b) and design Decision 6 now take the proposal JSON from the real `AssistantToolExecutor` tool result, not hand-written JSON.
  - They apply it through the real `PipelineProposalService` in the embedded-Postgres spec, assert the stored `pagination`, then run and assert exactly 3 requests and 4 rows.
  - `AssistantToolExecutorSpec` (mock-based) keeps only the verified-check assertions, in 1.3(a).
- **CR2 (exact request-count signal): addressed. The fixture matches live paging semantics.**
  - `RestPagination.next` for `Page` (`RestPagination.scala`, `case pg: Page`): `if (rowCount == 0 || pg.pageSize.exists(rowCount < _)) Right(None)`.
  - With `pageSize: 2`, pages 1 and 2 return 2 rows each, so paging continues. Page 3 is empty, so it stops. That is exactly 3 requests and 4 rows.
  - `firstUri` sets `page=1` (the default `pageParam` is `"page"`, and the default `startPage` is 1).
  - No `pageSizeParam` is set, so no size parameter is sent. The stub must default to page 1 when `page` is absent, which is the no-pagination run on main.
  - The log is cleared after apply.
  - `PipelineRunService.submit` is awaited (`RestPaginatedRunSpec` relies on this), so no in-flight request can race the clear.
- **CR3 (Decision 3 negative case and mutation (d)): addressed.**
  - 1.3(a) includes the tested-without, proposed-with negative case.
  - 3.4 is unconditional and names `requireVerifiedInlineRoot` (`AssistantToolExecutor.scala:231-249`).
  - 3.1 explicitly covers both the 1.2 leg and the 1.3(b) leg.
  - The negative case is genuinely red on main. On main the proposal side maps through `toRestApiConfigPayload` without `pagination` (`PipelineProposalProtocol.scala:91-103`), so a test_connection config without `pagination` matches, and the proposal is wrongly accepted.
- **CR4 (failable guards): addressed.** 3.5 routes the dry-run fetch through the paged path, so 1.5(ii) can go red. 3.6 defaults a `pagination` in the mapper, so 1.5(i) can go red.
- **CR5 (error-text contradiction): addressed.**
  - proposal.md, design.md Decision 2, the delta spec scenario and task 1.4 all now state `roots[<i>].config: <direct-create message>`.
  - Each round-1 non-blocking note was also taken up:
    - the `propose_patch_set` row was added;
    - `null` normalisation was added;
    - the stale schema `config` description is now corrected in task 2.5;
    - analyze validation now covers both branches.

**Exact error strings match the live code.**

- `{"style":"offset"}`: in `RestPagination.parse`, `offset` with only `style` passes the key check. `maxRequests` is absent, then `reqInt(fields, "limit", 1, 10000)` gives `Left("pagination.limit is required")`.
- `maxRequests: 101`: `optInt(fields, "maxRequests", 1, MaxMaxRequests)` runs before any style-specific field. `intOf` gives `pagination.maxRequests must be an integer from 1 to 100`.
- The prefix: `PipelineService.rootAddress(idx)` = `roots[$idx]` (`PipelineService.scala:319`). `validateRestConfig` already formats as `s"$address.config: ..."` (`PipelineProposalService.scala:323-329`), and `validateInlineSource` passes `address` (`:303`). So `roots[0].config: pagination.limit is required` is consistent with the house style.

**The exact strings make mutation 3.3 detectable, and the ordering supports this.**

- `validate` (`PipelineProposalService.scala:94-101`) and `apply` (`:204-210`) both run `validateStructure` before `dryRun`.
- With mutation (c), the dry run's `SourceService.validateRestCreate` still rejects, through `validatePagination` (`SourceService.scala:156`), but with the *unprefixed* message. So only an exact-string assertion goes red, which 1.4 specifies.
- Analyze has no `validateStructure`: the route goes `PipelineService.analyzeProposal` to `proposalAnalyze.analyzeProposal`, at `PipelineService.scala:206-207`. So Decision 2's added analyze check is necessary.
- With mutation (c'), the connectorId branch fails through `toDomain` with the unprefixed text, and the bare-url branch (`EphemeralRestConfig`, `PipelineProposalAnalyze.scala:321-331`) succeeds. Both are red against the exact string.
- `CombinedProposalService.validate` delegates to `pipelineProposalService.validate` with no outer prefix (`CombinedProposalService.scala:64`).

**Decision 4 (dry run stays single-request) is accurate.**

- `inferSchema`, `inferSchemaForConnector` and `inferSchemaForResolvedConnector` all issue one `issuePage`/`fetchFirstPage` (`RestApiConnectorDriver.scala:447-500`).
- Only `fetch(config, maxRows, …)` with no `fetchOverride` pages (`:504-513`).
- `dryRunRestSchema` uses the inference path (`SourceService.scala:217-249`).

**The root cause and its sole funnel are re-confirmed.**

- `ProposalRestApiConfig` has 11 fields and no `pagination` (`PipelineProposalProtocol.scala:50-62`). Its format is `jsonFormat11` (`:165-166`).
- `toRestApiConfigPayload` maps no `pagination`.
- `RestApiConfigPayload` uses `jsonFormat12`, with `pagination` included (`DataSourceProtocol.scala:666`).

**Every named spec file exists:**

- `ProposalRestApiConfigSpec`
- `AssistantToolExecutorSpec`
- `AssistantProposalToolSchemasSpec`
- `PipelineProposalServiceRestConfigSpec`
- `CombinedProposalServiceValidateSpec`
- `ProposalDryRunParitySpec`
- `ProposalDryRunRestSchemaSpec`
- `RestPaginatedRunSpec`

**Scope and contract.**

- Every ticket acceptance criterion is covered by a task: proposal leg 1.2, assistant leg 1.3, red on main via 1.6 and section 3.
- The HEL-1013 owner rulings are untouched.
- The schema change is description-only, and the drift check compares property names only.
- No migration is needed, and no client shape changes, so no seam test is required. Task 4.1 re-checks that.
- No overlap with the HEL-1163 or HEL-1898 files.

### Verdict: CONFIRM

### Non-blocking notes

1. **The `pagination: null` normalisation (Decision 3, task 2.3) is very likely a no-op. Its 1.3(a) subcase is green on main, so it is a guard, not a red test.**
   - spray's `ProductFormats.fromField` reads an explicit `JsNull` through `OptionFormat`, which yields `None`. So `test_connection`'s `RestApiConfigPayload` and the new proposal field both decode `null` as `None`, and `Some(JsNull)` never arises from wire JSON.
   - Label the null subcase a guard in the red-run evidence (red vs guard discipline). Do not claim a mutation proof for 2.3.
   - If 2.3 adds code, keep it trivial. My round-1 note assumed `Some(JsNull)` could occur, and it cannot from decode.
2. **Apply already runs the pipeline.**
   - `PipelineProposalService.finishPipeline` calls `pipelineRunService.submit(pipelineId, isDry = false, user)` synchronously (`PipelineProposalService.scala:632`).
   - The clear-then-run plan is still correct.
   - Also asserting the apply response's own `run` result (4 rows) would cover the user-visible first run for free.
3. **Task 2.2 (analyze): `resolveInlineSourceSchema` has no root index in scope.**
   - Thread `address` from `resolveOneProposalRootSchema` (`PipelineProposalAnalyze.scala:215-232`, where `address` is already computed), or do the check there before calling it.
   - Run the check before the connectorId branch's `RestApiConfigPayload.toDomain`, which would otherwise emit the unprefixed message once the mapper carries `pagination`.
4. **Task 1.4's `maxRequests: 101` case leaves the style implicit.**
   - Use a complete valid-style object, for example `{"style":"page","maxRequests":101}`.
   - Any valid style gives the stated message. A missing style would give the `pagination.style is required …` message instead.
5. **tasks.md has an empty `## Standing Constraints` heading.** Remove it or fill it.
