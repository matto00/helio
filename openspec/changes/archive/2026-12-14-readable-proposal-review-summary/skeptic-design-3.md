## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 792eedfc374f16c0d4e0d53023f97d35e6a11de1 (the change dir is untracked; artifacts read from disk).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` → `READY ... branch=feature/readable-proposal-review-summary/HEL-2042`.
- **Lane constraints** read (`.concertino/scratch/HEL-2042/lane-constraints.md`); no .env read, no servers started.
- **Context claims against the code:**
  - File sizes match: ProposalReview 227, ProposalReviewPage 256, CombinedProposalReview 158, CombinedProposalReviewPage 179,
    PipelineProposalSummary 214, PipelineProposalReview 83, PipelineProposalReviewPage 165, PatchSetReview 212,
    PatchSetReviewPage 287 (`wc -l`).
  - `ProposalReview.tsx`: `bindingIssue` at ~62-67 prints "Bound Output not found in this workspace"; the raw `outputId`
    fallback is at ~134-136; the Mapping row is at ~162-171.
  - `ProposalReviewPage.tsx`: `outputs` is filled only when `useDemoFixture = IS_DEV && !stateProposal`. So
    `outputsById` is `{}` on the real path, as Context says.
  - `CombinedProposalReview.tsx`: `boundOutputLabel` returns the raw id, and the Mapping row is at ~41-50.
  - `PipelineProposalSummary.tsx`: `summarizeConfig` produces 140-character JSON, and existing roots read `Existing source (<id>)`.
  - `PatchSetReview.tsx`: has `jsonBlock`, the shallow `changedFields`, and `staleTargetNames` printing `(${kind} ${id})`.
  - `createSummary.ts` prints `at step ${after.nodeStepId}`.
  All of these are accurate.
- **Shared formatter exists as described:** `shared/resourceNames/index.ts` exports these, with the signatures the design
  uses:
  - `NameIndex`, `createNameIndex`, `mergeNameIndexes`, `EMPTY_NAME_INDEX`;
  - `entriesFromProposal(kind, body)` and `entriesFromPatchSet(input, preview)`;
  - `resourceLabel`, `resourceBareName`, `kindNoun`, `kindFromWire`, `typePhrase`;
  - `fieldLabel`, `isNoiseField`, `formatScalar`;
  - `looksLikeId`, `scrubIdTokens`, `redactSecrets`.
  `ResourceKind` includes the `pipelineStep` and `panel` kinds that D1's `referenceKind` maps to. `selectStoreNameIndex`
  reads dashboards, pipelines, sources, all-Outputs and connectors, and triggers no fetch (`storeNameIndex.ts`).
  `fields.ts` is 35 lines, so there is room for the additions.
- **D2a loaders exist:**
  - `fetchAllOutputs` and `selectAllOutputsStatus` exist (`outputsSlice.ts:65, 397`).
  - `fetchSources` (void arg) exists, and the sources slice has an `idle|loading|succeeded|failed` status (`sourcesSlice.ts:37, 63`).
  - The idle guard mirrors `useResourceIndexing.ts:79-90`. The combined page already dispatches `fetchConnectors`, so
    the pattern is established there.
- **D3 inert set against the schema:** `dashboard-proposal.schema.json` marks `fieldMapping`, `aggregation`, `label` and
  `unit` with `deprecated: true`, and describes `chartType`, `xAxisLabel`, `yAxisLabel`, `seriesColors` and `sort` as
  "Legacy field, decoded but never applied". That is exactly the nine fields.
  - `config.fieldMapping` passthrough is also inert: the backend has
    `OutputPanelConfig(outputId, controls)` (`OutputPanel.scala:130`), which has no `fieldMapping`. So filtering config keys
    through the inert set is correct.
  - The frontend `ProposalPanel` lacks `config`, `dataSourceId`, `aggregation` and `sort`, and D3 now extends the type for them.
  - The frontend already marks `fieldMapping`, `label` and `unit` `@deprecated`. D8's "if present" covers `aggregation`.
- **D8:** helio-mcp `ProposalPanel` location matches the ticket. The change is type-only, and no MCP deploy is required (C8).
- **D5 impact hints "unchanged" is safe for AC2:** `PatchSetPreviewImpact.scala` produces only fixed sentences and quoted
  titles or rule names (`namingHint`), and never ids.
- **D6 dependencies exist:** `expectTapExpander` (`shared/ui/tapTargetTestUtils.ts:63`) and `redactSecrets`. The
  `password` key is redacted to `***`, so the spec's secret scenario can be met. The e2e support files the plan cites
  exist: `e2e/support/hel2039-chat-latest.ts`, `hel2041-tool-steps.ts`, `e2e/hel2032-refine-in-ask-dialog.spec.ts`,
  `evidencePath`.
- **Round-2 change requests resolved:**
  - CR1: D1 now states that the same rules apply at every level, and Testing adds the `secondaryInput`,
    `after.config.outputId` and `controls[].id` cases.
  - CR2: tasks 6.1 now runs mutations (a)-(j).
  - CR3: depth is 4 in both D1 and Risks.
  - CR4: D3 uses the subtraction rule, and the type extension is in D3 and task 4.0.
  - CR5: tasks 2.1, 2.2 and 2.3 cover all six new functions.
- **AC coverage:**
  - AC1 (summary, name, before/after): D1, D3, D4, D5 / spec Req 1-2.
  - AC2 (noise, Mapping): D1, D2b, D3 / spec Req 3.
  - AC3 (Show details): D6 / spec Req 4.
  - AC4 (all four kinds): D3, D4, D5, plus the e2e covering one test per kind.
  - AC5 (shared formatter): D1 and D2.
  Each AC has a task and a test or mutation. No scope drift: there is no backend, schema or API change, and no new
  request on the HEL-2154 route.
- **No placeholders:** there are no TODO/TBD items. The executor-verify items (the toast on a failed Outputs fetch, and
  re-verifying the inert set and the fingerprint keys) are bounded checks, not deferred decisions.

### Verdict: CONFIRM

### Non-blocking notes

- **Passthrough `config.outputId` (D3).** Per the schema, a passthrough `config.outputId` is inert:
  - on an `output` panel, the flat `outputId` always wins;
  - on a text or markdown panel, it is "silently inert".
  Rendering it through `summaryFields(config)` as a named Output would show a binding that is never applied. Treat
  `config.outputId` like the bound `outputId` and omit it (the "bound outputId has its own row" exclusion reads as
  covering it, but say so in code and in a test).
- **Proposal-local client ids in nested config.** In a pipeline proposal, a lane `secondaryInput.stepId` is a client id
  such as `s2`, not a database id. Under D1's reference rule it reads "a pipeline step". The rejoin line still names
  `step s2`, so nothing is lost. Consider seeding the pipeline-summary index with the proposal's client ids, so config
  rows read the same label.
- **Layout wording in D3.** "Column 1, row 1" implies a 1-based display of 0-based `x`/`y`. Pin the offset in the
  `ProposalReview` test so the wording and the preview grid agree.
- **Test file length.** `resourceNames.test.ts` is already 372 lines. Put the new cases in a sibling test file, per
  D1's own allowance and the ~400-line rule.
- **Patch-set `dashboard` layout updates.** These diff arrays of `{panelId, x, y, w, h}`. Under D1 they read as named
  panels plus numbers, which is bounded but terse. Show details carries the rest; this is acceptable as designed.
