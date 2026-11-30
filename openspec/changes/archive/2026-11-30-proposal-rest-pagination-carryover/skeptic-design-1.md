## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD e9969629ae50210b261f3af1202f6ef19dc6a4d8 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Root cause is real.** `PipelineProposalProtocol.scala:50-62`: `ProposalRestApiConfig` has 11 fields, none `pagination`. Its format is `jsonFormat11` (line 165-166), so an unknown `pagination` key is dropped on decode. `toRestApiConfigPayload` (lines 91-103) maps no `pagination`. `RestApiConfigPayload` (`DataSourceProtocol.scala:199-218`) does carry `pagination: Option[JsValue]`.
- **The design table names every dropping site; I found no missing one.** All backend REST-config decode and construct sites:
  - `ProposalRestApiConfig` is used only by `PipelineProposalAnalyze.scala:313`, `PipelineProposalService.scala:160` (dry run), `:303/:323` (validate) and `:477` (apply), and `AssistantToolExecutor.scala:240` (verified-equality check). All of them go through the one mapper.
  - Every other path is typed `RestApiConfigPayload`, which carries `pagination`: `AssistantToolExecutor.scala:190` (test_connection), `SourcePreviewRoutes.scala:64/89`, `DataSourceConfigCodec`, `PipelineProtocol.scala:69` (inline pipeline root and patch-set roots) and `PipelineRootWrites.scala:70`.
  - helio-mcp `pipelineProposalSourceSchema.config` is `z.record(z.string(), z.unknown())` (`helio-mcp/src/tools/pipelineProposal.ts:65`), so it passes the field through.
  - Frontend `resolvePipelineConnectorRef` spreads `...restConfig` (`frontend/src/features/proposals/utils/unresolvedConnectorRefs.ts:150-153`). `narrowRestApiConfigClient` is detection-only and never rebuilds the payload.
  - In `schemas/pipelines/pipeline-proposal.schema.json`, `config` is opaque. `check-schema-drift.mjs:760-772` compares only property names, so a description-only change is drift-safe.
- **The assistant failure mode is as described.** test_connection stores `VerifiedConfig.Rest(<RestApiConfigPayload incl. pagination>)` (`AssistantToolExecutor.scala:197`). The propose path compares against the pagination-less mapping (`:240`), so on main a paged, verified config can never match.
- **The validate and apply ordering supports Decision 2.** `validate` runs `validateStructure`, which reaches `validateInlineSource`/`validateRestConfig` (`PipelineProposalService.scala:94-101, 290-329`) before any dry-run fetch. `SourceService.createRest` already re-runs `validatePagination` at apply (`SourceService.scala:157`).
- **The test infrastructure claims hold, with one exception.** `RestPaginatedRunSpec` is a local Pekko stub plus `VerifiedEmbeddedPostgres` harness (lines 12-39), so it is reusable as 1.2 claims. `AssistantToolExecutorSpec` is **mock-based**, which matters for task 1.3 (CR1): `SourceService` is a Mockito mock by default (line 73), and `PipelineProposalService` is constructed with `null` repos (line 99).
- **Main spec and ticket consistency.** I checked against `openspec/specs/rest-source-pagination/spec.md`. The delta correctly keeps "root-schema dry run issues exactly one request" and the HEL-1013 owner rulings. No migration is needed: config is a JSON blob.

### Verdict: REFUTE

The design is substantively right: one type, one mapper, all clients pass the field through. The test plan does not yet meet the binding driver requirement for the assistant-authored leg, and two acceptance signals are not precise. These are artifact revisions only.

### Change Requests

1. **tasks.md 1.3: the assistant-authored end-to-end leg cannot be done as written, and it omits the paged run.**
   - `AssistantToolExecutorSpec` uses a mocked `SourceService` (line 73) and a `PipelineProposalService` with null repos (line 99). "Apply the emitted proposal and assert the stored source config carries it" there can at most capture a `createRest` argument, which proves nothing about the stored config.
   - The driver context requires a stored config and then a paged run against a stub for the assistant-authored source too. 1.3 has no run.
   - Revise 1.3 to state the harness:
     - The proposal JSON the executor actually emits (taken from the `propose_pipeline`/`propose_combined` tool result, not hand-written) is applied in the 1.2 embedded-Postgres and paged-stub spec through the real `PipelineProposalService`/`CombinedProposalService`.
     - The test reads back the stored source config and asserts `pagination` equals the sent object.
     - A real run then returns every page's rows, with an exact request count (see CR2).
   - The verified-check half can stay in `AssistantToolExecutorSpec`.
2. **tasks.md 1.2, 1.5 and the delta spec scenario: give an exact request-count acceptance signal and isolate the run's requests.**
   - "Request log shows the paged requests" is not a pass/fail signal.
   - Per the main spec, `page` style ends only on a short or empty page. Three full pages of 2 rows at `pageSize: 2` take **four** requests. A short third page takes three.
   - Name the fixture and the exact count.
   - Apply also issues non-run requests against the same stub (the validate/apply dry-run schema fetch, plus `createRest`'s schema inference). The count assertion must cover only the run's requests (for example, clear the log after apply), or state the full expected total.
   - The same applies to 1.5's "runs one request" guard.
3. **tasks.md 1.3 and 3.1: test and mutation-prove Decision 3's negative case, and make mutation (d) unconditional.**
   - Decision 3 states a consequence that no task tests: a config tested *without* `pagination` and proposed *with* it is unverified.
   - Add that test to 1.3.
   - Make 3.1(d) mandatory. For example, mutate `requireVerifiedInlineRoot` (`AssistantToolExecutor.scala:240`) to compare with `pagination` stripped from both sides; the negative test must go red. As written, (d) applies only "if the implementation adds special handling", so the assistant equality leg can ship with no mutation proof.
   - State that mutation (a) is run against both the 1.2 proposal leg and the CR1 assistant leg.
4. **tasks.md 1.5 and 3.1: the single-request guards need a failing mutation.**
   - 1.5 is correctly labelled a guard, but nothing shows it can fail.
   - Add a mutation that makes the proposal root-schema dry run follow `pagination`, for example routing `dryRunRestSchema`'s fetch through the paged path. Record it red, then restore.
   - Do the same for the no-`pagination` guard, for example by defaulting a `pagination` in the mapper.
5. **proposal.md and design.md contradict each other on error text.**
   - proposal.md ("What Changes", bullet 2) says the rejection uses "the same rules and messages as direct REST source create".
   - design.md Decision 2 prefixes the message with the root address (`roots[i].config: pagination.limit is required`).
   - Pick one and make proposal, design, the delta spec ("naming the offending field") and test 1.4's assertion agree on the exact expected text.

### Non-blocking notes

- **design.md's table omits one assistant-authored path.** That path is `propose_patch_set`/refinement pipeline create with an inline root (`PipelineProtocol.scala:69` `restConfig: Option[RestApiConfigPayload]`, `PatchSetPipelineResolvers.scala:138`, described in `RefinementEditShape.scala:273`). It does **not** drop `pagination` (typed `RestApiConfigPayload`), but add the row so the table is demonstrably complete. The model is not told about `pagination` there either; the description is optional scope.
- **Normalise `pagination: null` in the equality check.** Under Decision 3, a test_connection config with `"pagination": null` and a proposed config without the key compare as `Some(JsNull)` versus `None` and read as unverified. Normalising null to absent on both sides, matching Decision 2's null-as-absent rule, avoids that.
- **The proposal schema's `config` description is already stale.** `pipeline-proposal.schema.json:54` still says `rest_api -> {url, method?, auth?, headers?}`, and `auth` is rejected. Since task 2.4 edits this description anyway, correct it to the connectorId/url/newConnector shape while adding `pagination?`.
- **Analyze's legacy bare-URL branch never sees `pagination`.** `PipelineProposalAnalyze.scala:321-331` builds an `EphemeralRestConfig`, which has no `pagination`. That is fine because analyze is single-request, but it means analyze relies entirely on `validateRestConfig` for malformed-pagination rejection on that branch. Confirm `analyze-proposal` runs that validation, or note that it does not.
