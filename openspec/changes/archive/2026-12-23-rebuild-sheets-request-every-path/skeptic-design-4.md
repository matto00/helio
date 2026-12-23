## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed cold against the live tree at HEAD 8969f98fea5a28c3f74cb8ef3b98adf093f9a74e (the change dir is untracked; artifacts
read from disk: ticket.md, proposal.md, design.md, tasks.md, specs/{source-config-edit,google-sheets-source,google-sheets-feature-flag}/spec.md).

### What I verified (with evidence)

**Round-3 CR1 (Sheets detection, loading state): resolved.**
- D8 now picks the Sheets branch from the loaded connector's config (`authType === "oauth2"` and `oauthProvider === "google_sheets"`),
  mirroring the server's `GoogleSheetsSourceConfig.isSheetsConnector` (used in `SourceService.normalizeForConnector`, SourceService.scala:274-283).
  `brandOfConnector` is explicitly rejected.
- The loading state is specified (no request controls, Save disabled), and so is the failed-list fallback (today's REST controls plus the
  server's 400). Task 2.5 puts both detection-by-config and the loading state in the jest RED.
- **Coherence with existing tests.** `EditSourceSettings.test.tsx` mocks `fetchConnectors` to resolve `[]` (lines 20-22). Its tests query
  controls synchronously after `open()` (e.g. line ~104 `getByRole("textbox", {name: "Endpoint path"})`), so a loading gate will turn them
  red until they await the load. D8 says these tests are "updated to load them, listed in the PR". After the load, `conn-1` is not in the
  `[]` list, so the REST controls render and the `getByText("conn-1")` assertion still holds. This is a test-setup change, not an
  assertion change, and it is disclosed.
- **"Untouched save sends nothing".** While loading, Save is disabled, so nothing is sent. After the load, the Sheets branch sets `parameters`
  only when one of the three keys is touched. `buildConfigPatch` sends only touched keys (editSourceSettings.ts:239-240 sends
  `state.parameters`, initialised from the whole stored map at :145). The scenario holds, and the "whole stored map" rule matches what the
  builder already does.

**Round-3 CR2 (fourth requirement in the delta): resolved.**
- I diffed the delta's "The source detail panel edits REST and SQL settings" against `openspec/specs/source-config-edit/spec.md:165+`. The
  live text and all 6 live scenarios are kept verbatim, plus the Sheets carve-out and the "Editing a Sheets source's range" scenario.
- I also diffed the three other MODIFIED requirements (live lines 9-125) against the delta. They are pure additions and no live scenario
  was dropped.
- The google-sheets-source delta is the live requirement with the "not re-derived in this change" sentence replaced. All 3 live scenarios
  are kept.

**Round-3 CR3 (null-repo scope and test wiring): resolved.**
- D1 now states that fail-closed applies to every connector-backed REST edit, infer and test in a wiring with no repo, and that production
  always wires one. I confirmed the production wiring at ApiRoutesPipelineWiring.scala:119.
- D1 names `SourceConfigEditReinferSpec.scala:59`, gives the grep, and requires a wiring-only fix disclosed in the PR. Task 2.4 matches.
- The curated message equals `checkConnectorKind`'s today (SourceService.scala:291-292).

**Round-3 CR4 (flag vs validation order): resolved and consistent in three places.**
- D2 runs request checks and `SourceConfigValidation.rest` first, then the flag, then parameter validation and derivation.
- The source-config-edit delta says the flag is checked "after the rules above and before that parameter validation".
- The google-sheets-feature-flag delta's "Source config edit refused ... even with invalid parameters" scenario gives 403, because
  parameter validation comes after the flag.
- Task 2.1 covers flag-off with `rowCap: 25001`, which gives 400.
- This matches create's order, where `validateRestCreate` validates before `normalizeForConnector` (SourceService.scala:150).

**Other checks**
- `normalize` sets `body`/`bodyContentType`/`pagination`/`rateLimit` to None and `rowShape` to HeaderRow. That matches D2's derived-key
  list and the delta's added "no rate limit".
- `SourceService.configEdit` (SourceService.scala:76) builds `SourceConfigEditService` today without connectorRepo or featureGate. D1's
  explicit constructor passing covers it.
- `PipelineProposalAnalyze` (361 lines) already receives `sourceService`, so the derivation can reach it. Its split-if-over-400 is planned.
- The live "Row shape survives an unrelated edit" and "Edited method is refused" scenarios are consistent with the tuning-only rule and the
  new 400.

### Verdict: CONFIRM

The four round-3 change requests are genuinely resolved. I found no placeholder, contradiction or uncovered AC that blocks implementation.

### Non-blocking notes
- **D1 fallout list omits analyze-proposal.** `ProposalReadLimitStatusSpec.scala:47` builds its `SourceService` with `connectorRepo = null`.
  At :81-83 it analyzes a connectorId REST root and expects 422. Under D1 + D4 (analyze calls `derive`; null repo fails closed) it will
  answer the curated 400 instead.
  - The binding rule is already written: never a pass-through, wiring-only fix, found by D1's `new SourceService(` grep.
  - So the executor should pass the connector repo there, not change the assertion, and list it in paths.md and the PR with the
    edit/infer/test wirings.
  - `SourceConfigEditSpec.scala:32` (`connectorRepo = null`) is another likely site for the same fix.
- **D8 wording.** "(status not `succeeded`)" literally includes `failed`, which the next sentence sends to the REST fallback. Read the
  loading state as `idle | loading`.
- **Save is not in the REST child.** The Save button lives in `EditSourceSettings.tsx`, while the connectors fetch is in
  `EditSourceSettingsRest.tsx:41-46`. The "Save disabled while loading" rule needs the connectors status read in the parent, for REST
  only: SQL must stay ungated.
- **Delta wording.** The delta's loading-state sentence omits "Save disabled", which D8 and task 2.5 have. That is acceptable, since D8 binds.
- **Feature-flag delta wording.** It says config edits are "answered 403" without the "that passes validation" qualifier. That matches the
  live wording for source create, which has the same validation-first order, so it is not a contradiction.
