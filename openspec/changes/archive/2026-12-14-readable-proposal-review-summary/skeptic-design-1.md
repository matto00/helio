## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 792eedfc374f16c0d4e0d53023f97d35e6a11de1 (change dir untracked, no commits on the branch yet).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ... branch=feature/readable-proposal-review-summary/HEL-2042`.
- Line counts in design.md Context all match `wc -l` (227/256, 158/179, 214/83/165, 212/287, createSummary 38).
- Context claims about the components hold on reading the code: Mapping row at `ProposalReview.tsx:163-172` and
  `CombinedProposalReview.tsx:41-50`; raw `outputId` fallback at `ProposalReview.tsx:136` and
  `CombinedProposalReview.tsx:23`; `summarizeConfig` 140-char JSON at `PipelineProposalSummary.tsx:14-18`;
  `Existing source (<id>)` at `:26`; `PatchSetReview.tsx` shallow `changedFields` + JSON `formatFieldValue` (`:48-67`),
  raw `<pre>` panes (`:199-208`), `(<kind> <id>)` in the stale banner (`:29`).
- `shared/resourceNames/` exports match D1's list (`index.ts`); `formatScalar` returns "N items" / "an object" for
  arrays/objects (`fields.ts:28-35`); `isNoiseField` drops every `*Id` key (`fields.ts:12-14`);
  `entriesFromProposal("pipeline", ...)` returns `[]` (`entries.ts:56`); `selectStoreNameIndex` reads only loaded
  slices and fetches nothing (`storeNameIndex.ts`).
- e2e reachability without a model call: feasible. `ProposalHandoff.tsx:39/61/84/106` navigates with
  `{state: {proposal|patchSet}}`; `e2e/support/hel2039-chat-latest.ts:88` route-stubs a conversation with a
  `propose_dashboard` pair; `e2e/hel2032-refine-in-ask-dialog.spec.ts:68` fakes only `POST /api/refinements` and lands on
  `/patch-sets/review` with real ids. Claim confirmed.
- HEL-1547 "drop the Mapping row": confirmed correct. `schemas/dashboards/dashboard-proposal.schema.json` marks
  `fieldMapping`, `aggregation`, `label`, `unit` `deprecated: true` (lines 51, 56, 94, 99) and says apply emits only
  `{outputId}`; showing the Output's own mapping would restate another object. D8's set of four is exact.

### Verdict: REFUTE

### Change Requests

1. **D3 shows inert settings, contradicting AC2.** D3 cites "a chart's `chartType`" as a meaningful extra. The schema
   (`dashboard-proposal.schema.json` ~78-112) says `chartType`, `xAxisLabel`, `yAxisLabel`, `seriesColors` and `sort` are
   all "Legacy field, decoded but never applied". The frontend type's doc says the same (`features/dashboards/types/proposal.ts`
   header comment). Add all five to the D3 omit list. Also reconsider omitting `config` wholesale: per the schema it is an
   effective passthrough (`text/markdown {content}`, `image {imageUrl}`). Pin "inert fields never shown" with a test
   that covers all nine inert fields (four deprecated plus five legacy), and spell the set out in the spec's Noise
   requirement.

2. **The Context claim "builds `outputsById`" is misleading, and the real handoff path cannot name a bound Output.**
   `ProposalReviewPage.tsx` fills `outputs` only when `useDemoFixture` (`IS_DEV && !stateProposal`, lines 66-90). On the
   real path (router state from `ProposalHandoff`), `outputsById` is `{}`. Two consequences:
   - (a) D3's name chain (`outputsById` -> index -> "an existing Output") resolves only through the store. The store's
     all-Outputs list is loaded only when the command palette opens (`useResourceIndexing.ts:88-90`). So on the path
     users actually take, every Output row reads "an existing Output", which does not meet AC1's "its name".
   - (b) Because `bindingIssue` is "kept unchanged" (D2), every output panel on that path shows the false warning "Bound
     Output not found in this workspace" (`ProposalReview.tsx:65`). That is misinformation in the very default view this
     ticket redesigns.
   
   Revise Context to say this accurately, and decide in design.md how the dashboard review names bound Outputs on the
   real path. Example: on that route only, when a state proposal is present, dispatch the existing read-only
   `fetchAllOutputs` if its status is idle. That is not the pipeline-proposal route HEL-2154 concerns, and the
   self-imposed "no new fetch" non-goal is not in the ticket. Also decide how `bindingIssue` behaves while the Outputs
   are not loaded: it must not claim "not found". If you deliberately keep the fallback instead, record it as an owner
   decision rather than an "Accepted" risk. Whichever you choose, the e2e must reach each review through the real handoff
   with the store not warmed (no palette open), so the naming is proven on the path users take.

3. **`changedFieldPaths` hides real changes as noise.** D1 skips "noise keys at any level", and `isNoiseField` treats
   every `*Id` key as noise. A patch-set panel update that rebinds `config.outputId` would therefore read "No visible
   changes". The same applies to a step's secondary `sourceId`, an Output's `nodeStepId`, or a form's `dataSourceId`.
   Pointer fields such as these change what the dashboard shows; they are not bookkeeping.
   
   Required: in both `changedFieldPaths` and `summaryFields`, render `*Id` reference keys whose kind is knowable as named
   references (`resourceLabel` via the index, else the type phrase, e.g. "Output: the Revenue Output -> the Orders
   Output"). Drop only true bookkeeping (`id`, timestamps, `ownerId`, `meta`). Add a test for a rebinding update, and a
   test that a panel create's bound Output is named.

4. **Nested step configs collapse to "an object" / "N items", and an update can read "1 item -> 1 item".**
   `summaryFields` is top-level only and formats objects and arrays with `formatScalar`. Most real step configs
   (`pipelineStepConfigs.ts`) are nested:
   - filter `conditions[]`, sort `sortBy[]`, aggregate `groupBy[]` and `aggregations[]`, assert `rules[]` would read
     "N items";
   - rename `renames{}`, cast `casts{}`, join/union/lookup `secondaryInput{}` would read "an object".
   
   That makes the pipeline review less informative than today's JSON, which misses AC1's point. `changedFieldPaths`
   compares arrays whole and formats them the same way, so editing a filter condition yields a change row whose before
   and after read identically ("1 item -> 1 item").
   
   Required:
   - (a) `formatFieldValue`/`summaryFields` render one level of structure readably and bounded: an object of scalars as
     "k: v, k2: v2" (or "a -> b" for rename/cast-style maps), and an array of flat objects item by item from their
     scalar values (e.g. "status = open; amount > 10"), truncated with a count.
   - (b) `changedFieldPaths` never emits a row whose formatted before equals its formatted after. Recurse into
     equal-length arrays by position, or fall back to a distinguishable rendering.
   - (c) Tests use real config shapes (filter, rename, aggregate, join secondaryInput) and a patch update to
     `config.conditions[0].value`.

5. **D5 keeps an id in the default view.** The "describeCreate line when it has one" rule keeps an id there:
   `createSummary.ts` prints ``at step ${after.nodeStepId}``, which is a real step UUID for an Output create on an
   existing pipeline. The spec's Noise requirement forbids that. Required: `describeCreate` names the step via the index,
   or drops the clause when the value `looksLikeId`. Update `PatchSetReviewCreateSummary.test.tsx` accordingly, adding a
   UUID `nodeStepId` case.

### Non-blocking notes

- Pages that add `useAppSelector(selectStoreNameIndex)` need the `pipelines`, `sources`, `outputs` and `connectors`
  reducers in their test stores. `ProposalReviewPage.test.tsx` builds a store with only `dashboards`. Expect those
  fixtures to change, and list them in the executor's report.
- The summary shows redacted secrets as "hidden" while the details pane shows `***`. That is consistent with the spec,
  but a genuine value of `***` would also read "hidden". This is acceptable.
- The e2e matrix is 4 kinds x 2 widths x 2 themes. Consider covering both themes at one width to keep shard weight
  near the median.
