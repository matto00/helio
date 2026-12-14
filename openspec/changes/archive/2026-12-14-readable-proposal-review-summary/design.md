## Context

At 792eedfc3 four review screens render agent proposals; each is a presentational component inside a page that owns
the data:

- Dashboard: `features/dashboards/ui/ProposalReview.tsx` (227 lines) in `ProposalReviewPage.tsx` (256). The page fills
  `outputsById` ONLY on the DEV demo-fixture path (`IS_DEV && !stateProposal`, ~66-90); on the real path (router state
  from `ProposalHandoff`) `outputsById` is `{}`, so today every output panel prints its raw `outputId` (~136) AND shows
  the false warning "Bound Output not found in this workspace" (`bindingIssue`, ~65). Editable panel titles, remove
  panel, a layout preview. Shows a "Mapping" row (~163-172) from the inert panel-level `fieldMapping` (HEL-1547).
  The store's all-Outputs list (`state.outputs.allItems`, `fetchAllOutputs`) is loaded only when the command palette
  opens (`useResourceIndexing.ts:88-90`).
- Combined: `features/proposals/ui/CombinedProposalReview.tsx` (158) in `CombinedProposalReviewPage.tsx` (179).
  Reuses `PipelineProposalSummary` for the pipeline half; its own `DashboardPanelRow` prints the raw `outputId`
  (`boundOutputLabel`) and the "Mapping" row (~41-49). The `$pipelineOutput` sentinel reads "This pipeline's own
  output".
- Pipeline: `features/pipelines/ui/proposalReview/PipelineProposalSummary.tsx` (214) inside
  `PipelineProposalReview.tsx` (83) / `PipelineProposalReviewPage.tsx` (165). Step config is a 140-character
  `JSON.stringify` (`summarizeConfig`), source config values are `JSON.stringify` for non-strings, an existing source
  prints `Existing source (<id>)`.
- Patch set: `features/patchSets/ui/PatchSetReview.tsx` (212) in `PatchSetReviewPage.tsx` (287; holds both the
  `patchSet` input and the `preview`). Header is raw `edit.kind`/`edit.op`; `update` shows a shallow changed-key list
  with JSON values (`formatFieldValue`), so a `config` change reads as two JSON blobs; create/delete show two
  `<pre>` JSON panes; the stale conflict message prints `(<kind> <id>)`. `createSummary.ts` (HEL-1639) has one
  readable line for some creates.

The assistant's `ProposalHandoff.tsx` only links to these pages (no JSON); the refinement dialog (HEL-2032) lands on
the patch-set review page. So these four components are the whole surface.

The shared formatter `frontend/src/shared/resourceNames/` (HEL-2041, design D1) provides `NameIndex`
(`createNameIndex`, `mergeNameIndexes`, `EMPTY_NAME_INDEX`), `entriesFromProposal`/`entriesFromPatchSet`,
`resourceLabel`/`resourceBareName`, `kindNoun`/`kindFromWire`, `fieldLabel`, `isNoiseField`, `formatScalar`,
`looksLikeId`/`scrubIdTokens`, `redactSecrets` (mirrors backend `SecretRedaction`), and the only Redux adapter
`storeNameIndex.ts` (`selectStoreNameIndex`).

## Goals / Non-Goals

**Goals:** the four acceptance points on all four screens, reusing the shared formatter; HEL-1547's Mapping row gone;
helio-mcp `@deprecated` markers.

**Non-Goals:** a per-kind visual diff widget (layout drawings, chart previews); any backend, schema or API change;
any new request on the pipeline-proposal review route (D2a); fixing HEL-2154 (the pipeline-proposal review route's intermittent error in
hel1585's route tour).

## Decisions

**D1. Formatter additions live in `shared/resourceNames/`, not a fork.** Add (with tests in
`resourceNames.test.ts` or a sibling test file). `formatScalar`/`isNoiseField` themselves are NOT changed (HEL-2041
behaviour stays pinned).

- **Bookkeeping vs references.** New `isBookkeepingField(key)` in `fields.ts`: true only for `id`, `createdAt`,
  `updatedAt`, `lastUpdated`, `ownerId`, `meta` (and `fingerprint`/`version`-style keys if the patch-set preview
  carries them; executor checks `types/patchSet.ts`). New `referenceKind(key)`: the `ResourceKind` a `*Id` key points
  at when knowable (`outputId` → output, `sourceId`/`dataSourceId` → dataSource, `nodeStepId`/`stepId`/`parentStepId`
  → pipelineStep, `pipelineId` → pipeline, `dashboardId` → dashboard, `connectorId` → connector, `panelId` → panel),
  else `undefined`. A `*Id` key with no knowable kind is dropped like bookkeeping. A reference key is NEVER dropped:
  it renders as a named reference (`resourceLabel({kind, id}, index)`, else the type phrase), so a rebinding is
  visible. A plain value that `looksLikeId` under a non-reference key reads "an id".
- **The same rules apply at every level rendered.** `formatFieldValue` (and every nested rendering below) drops
  bookkeeping keys, renders reference keys as names via the index (else the type phrase), and renders an id-shaped
  value under a non-reference key as "an id", at whatever depth it renders — e.g. a join step's
  `secondaryInput: {kind: "source", dataSourceId: "<uuid>"}` reads "Kind: source, Data source: the Orders data source"
  (or "a data source"), a panel create's `config: {outputId: "<uuid>"}` names the Output, a `controls[]` item's `id` is
  dropped. No rendering path in this module may emit a raw id.
- `formatFieldValue(value, index?)` in `fields.ts`, bounded (each rendering truncated to 80 characters with "…" and
  a "+N more" count where items are dropped):
  - scalars / `null` / `undefined` → `formatScalar` ("none" for nullish);
  - an array of scalars → the scalars joined with ", ";
  - a plain object of scalars → "k: v, k2: v2" with `fieldLabel` keys (a map whose values are all strings, e.g.
    rename/cast maps, reads "old → new" pairs);
  - an array of flat objects → each item rendered from its scalar values joined by spaces (e.g. a filter condition
    `{column: "status", operator: "eq", value: "open"}` → "status eq open"), items joined with "; ";
  - anything deeper → the count / "an object" fallback (the toggle carries the rest).
- `fieldPathLabel(path: (string | number)[])` in `fields.ts`: labels joined with " › ", array positions as
  "item N" (1-based).
- `summaryFields(record, {index, omit?})` in a new `summaryFields.ts`: the entries of a plain object after
  `redactSecrets` (a redacted value reads "hidden"), bookkeeping dropped, references named per above, others
  `formatFieldValue`; nullish, empty-string, empty-array and empty-object values skipped; `omit` drops extra keys.
  Returns `{key, label, value}` rows. Used for step config, source config, create-edit bodies and panel extras.
- `changedFieldPaths(before, after, {index, maxDepth = 4})` in `summaryFields.ts`: a structural diff that recurses into
  plain objects present on both sides, and into arrays of equal length by position, up to `maxDepth`; arrays of
  different length are compared whole. Emits `{path, label, before, after}` with formatted values; bookkeeping keys
  skipped at every level; references named; values redacted ("hidden → hidden" for a changed secret). Invariant: it
  NEVER emits a row whose formatted before equals its formatted after; when two different raw values format equally
  (truncation, a secret, an over-deep object) the row falls back to "changed" for both sides' description
  ("<label>: changed (see details)"). Replaces `PatchSetReview.changedFields`.

All of these are framework-free (the no-React/Redux import test from HEL-2041 keeps covering the folder).

**D2. Names come from a `NameIndex`, never ids.** Each review component takes an optional `nameIndex: NameIndex`
prop (default `EMPTY_NAME_INDEX`), so components stay presentational and tests need no store. Each page builds it
with `useMemo` and `useAppSelector(selectStoreNameIndex)`: `mergeNameIndexes(createNameIndex(<proposal entries>),
storeIndex)` where proposal entries are `entriesFromProposal(kind, proposal)` / `entriesFromPatchSet(patchSet,
preview)`, plus (dashboard page) one `output` entry per `outputsById` item. References render with `resourceLabel`/
`resourceBareName`; unknown → "an existing Output" / "an existing data source" / type phrase, never the id.

**D2a. Loading names on the real path.** The dashboard review page and the combined review page, when a proposal is
present, dispatch the existing read-only `fetchAllOutputs()` once if `selectAllOutputsStatus` is `idle` (the same
guard `useResourceIndexing` uses), and build `outputsById` from `selectAllOutputs` on the real path (the DEV
demo-fixture path keeps its own `fetchOutputs` call unchanged). The combined page also dispatches the existing
sources list fetch once when that slice is `idle`, so existing-source roots in its pipeline half are named; the
patch-set page needs none (its targets are named from the previewed before/after via `entriesFromPatchSet`, which
the preview response already carries). The pipeline-proposal review route (`/pipeline-proposals/review`, the route
of HEL-2154's intermittent error in hel1585's route tour) gets NO new request: an existing-source root there is named
from the store when the sources slice is already loaded, else reads "An existing data source" (the source is not
being changed by the proposal; Show details carries its id). This trade-off is deliberate, driven by the driver's
instruction not to change that route's data loading while HEL-2154 is open.

**D2b. `bindingIssue` never claims "not found" while Outputs are unloaded.** `ProposalReview` takes an
`outputsStatus` prop (`"loading" | "succeeded" | "failed" | "idle"`; the demo path passes `succeeded` once its own
fetch resolves). "Bound Output not found in this workspace" is shown ONLY when status is `succeeded` and the id is
absent from `outputsById`. While loading or idle: no issue line, and the Output row reads "Loading…" (as
`aria-busy` text, not a spinner). On `failed`: no issue line; the row reads "an existing Output". "No Output bound"
(no `outputId` at all) is unchanged. Accept stays enabled exactly as today (it never depended on `bindingIssue`).
The same rule applies to the combined review's rows. A failed Outputs fetch is not surfaced as an error on the
page (the review is still usable); the executor checks whether the slice's own failure raises a toast and reports it.

**D3. Dashboard and combined panel rows.** Remove the "Mapping" row in both (HEL-1547: drop, not replace with the
Output's mapping — the Output's own config is not in the proposal and fetching it would be a new request; the Output
is named and reviewable on its own page). Output row: the bound Output's name (`outputsById` name, else index, else
"an existing Output"; the combined sentinel keeps "This pipeline's own output"). Panel type shown as a plain word
(`fieldLabel(type)`). **Inert panel fields are never shown** (the full set, from `schemas/dashboards/
dashboard-proposal.schema.json` ~51-112 and the frontend `features/dashboards/types/proposal.ts` header; the
executor re-verifies it and reports any difference): the four deprecated `fieldMapping`, `aggregation`, `label`,
`unit` and the five legacy never-applied `chartType`, `xAxisLabel`, `yAxisLabel`, `seriesColors`, `sort`. The
rule is a subtraction: every panel field is shown via `summaryFields` EXCEPT the inert nine, `title`, `type`,
`layout` and the bound `outputId` (each of those four has its own row or control). So `content`, `url`/`imageUrl`,
`orientation`, `controls` (applied on output panels, HEL-1193), the passthrough `config` entries (its keys also go
through the inert-set filter) and any later applied field all show. A form's `dataSourceId` names its dataset via the
index. The frontend `ProposalPanel` type (`features/dashboards/types/proposal.ts`) is extended to mirror the schema
for every field the reviews read (`config`, `dataSourceId`, `aggregation`, `sort` and any other schema field it lacks,
the inert ones marked `@deprecated`), so the review code and the nine-field test need no casts; the executor lists
the fields added. One exported constant `INERT_PROPOSAL_PANEL_FIELDS` (in the
dashboards feature, next to the type) is the single list both reviews use, pinned by a test that sets all nine on a
panel and asserts none of their labels or values appears. The dashboard Layout row stays (it is real placement) but reads as
words: "Column 1, row 1 · 6 × 4" — no change in behaviour, only text. "Includes a custom background" stays in both.

**D4. Pipeline summary.** `summarizeConfig` (JSON) is replaced by a `<dl>` of `summaryFields(step.config)`; a step
config with nothing meaningful shows "No settings". Root: existing source → "Existing data source: <name>" via the
index (kind `dataSource`), else "An existing data source"; new source → "New <type> source "name"" plus
`summaryFields(source.config)` (secrets redacted, `auth`/headers values hidden by `redactSecrets`). Step type shown
as now; client ids (`s1`, root client ids) are proposal-local labels, not database ids, and stay as the lane and
rejoin labels, except a value that `looksLikeId`, which is scrubbed. Output rows unchanged except values go through
the formatter. File is 214 lines: if it would pass ~400 the row components move to a sibling file.

**D5. Patch-set edits.** Header: `<Op word> <kind noun>` plus the item's name (`after|before` `name`/`title`, else the
index for the target id, else nothing), e.g. "Update panel · Revenue by month". Update: `changedFieldPaths(before,
after)` rows `label: before → after` (values `formatFieldValue`); when every changed path is noise, one line "No
visible changes". Create: `describeCreate` line when it has one, then `summaryFields(after)`. `describeCreate` (`createSummary.ts`)
is changed to take the `NameIndex`: its "at step X" clause names the step via the index (`resourceLabel`, kind
`pipelineStep`) and is dropped entirely when the step is not named and the value `looksLikeId` (a proposal-local
client id that is not id-shaped may stay); its `$ref` panel clause keeps the ref label only when it does not
`looksLikeId`. `PatchSetReviewCreateSummary.test.tsx` gains a UUID `nodeStepId` case (absent from the line) and a
named-step case. Delete: "Removes the
<name> <kind>" (or the type phrase). Impact hints unchanged. Raw before/after JSON moves behind each edit's
"Show details" (D6). The stale-conflict banner names targets via the index: "edit 2 (the Revenue panel)" / "edit 2
(a panel)", no id. `jsonBlock`/`changedFields`/`formatFieldValue` local helpers are deleted.

**D6. One shared `ReviewDetails` component** at `features/proposals/ui/ReviewDetails.tsx` (+ `.css`), used by all
four screens: `<button type="button" aria-expanded aria-controls>` labelled "Show details" / "Hide details"
(an optional `label` prop gives it an accessible name per edit, e.g. "Show details for edit 2", while the visible text
stays "Show details"); the region (an `id` from `useId`) is NOT mounted while collapsed; content is
`<pre className="mono">` of `JSON.stringify(redactSecrets(value), null, 2)` (for a patch-set edit, two labelled
blocks "Before" and "After"). Native button keyboard behaviour; `:focus-visible` ring; 44px tap target via the
repo's sized `::after` expander pattern (DESIGN.md "44px touch floor", guarded by `expectTapExpander()` in a
`ReviewDetails.css.test.ts`, as HEL-2041 did). Placement: dashboard, pipeline and combined reviews get one toggle at
the end of the modal body (raw proposal as received, before local title edits); the patch set gets one per edit.
`<pre>` scrolls horizontally inside the modal (`overflow-x: auto`, `max-height` with vertical scroll) so it never
widens the modal at 390px.

**D7. Styling.** Use DESIGN.md tokens only; summary rows reuse each screen's existing `__meta`/`__meta-row` `<dl>`
styles; values are plain text, not `mono`, except genuine code-like values (none by default). Before/after uses the
existing `patch-set-review__change-*` classes with the `→` arrow kept `aria-hidden`; an added field reads
"none → x", a removed one "x → none". No new colours.

**D8. helio-mcp.** In `helio-mcp/src/apiTypes/panels.ts` `ProposalPanel`, add `/** @deprecated Ignored when the
proposal is applied: set it on the Output's config instead (HEL-1440). */` on `fieldMapping`, `aggregation`, `label`
and `unit` — exactly the four fields the schema marks `deprecated: true` (`schemas/dashboards/
dashboard-proposal.schema.json` ~51-100; executor re-verifies the set). Also mark the same four in the frontend
`features/dashboards/types/proposal.ts` `ProposalPanel` if present there. Type-only, no MCP deploy (C8). If any
helio-mcp lint/test rule flags use of a deprecated member in its own code, the executor reports it rather than
removing the field.

**D9. Files stay under ~400 lines.** Check each file's line count before and after; `PatchSetReview.tsx` sheds its
diff helpers to the shared module and its row to `PatchSetEditRow.tsx` if needed; `PipelineProposalSummary.tsx`
splits row components out if it would pass ~400. `ProposalReviewPage.tsx` (256) and `PatchSetReviewPage.tsx` (287)
only gain a `useMemo`.

## Risks / Trade-offs

- On the pipeline-proposal review route only, an existing-source root may read "An existing data source" when the
  sources slice is not already loaded (D2a, deliberate while HEL-2154 is open); never the id; the id stays reachable
  in Show details. On the dashboard and combined routes, names load via the existing list fetches (D2a). If the
  Outputs fetch fails, rows read "an existing Output" and no false "not found" warning is shown (D2b).
- The two added list fetches are one request each per page visit, only when the slice is idle; they count against
  the 120/60 s `/api` budget like any page load.
- Hiding the Mapping row removes information some reviewer may have read; but that information was false (never
  applied). Accepted per HEL-1547's "drop the row" option; the raw JSON still carries it under Show details.
- `changedFieldPaths` depth 4 can still collapse deeper changes to "an object → an object"; the toggle shows the
  rest.

## Testing

Red first, raw runner output committed as `.txt` in the change dir before implementation:
- `shared/resourceNames`: `isBookkeepingField`/`referenceKind`; `formatFieldValue` with REAL step config shapes from
  `features/pipelines/types/pipelineStepConfigs.ts` (filter `conditions[]`, rename `renames{}`, cast `casts{}`,
  aggregate `groupBy[]`/`aggregations[]`, join `secondaryInput{}`, sort `sortBy[]`), truncation with "+N more", id items
  dropped; `fieldPathLabel` incl. array positions; `summaryFields` (bookkeeping dropped, references named or type
  phrase, secret → "hidden", empty skipped, omit); `changedFieldPaths` (nested `config.chartType` leaf; a rebinding
  `config.outputId` update names both Outputs; `config.conditions[0].value` changed → a position row, never "1 item →
  1 item"; one-sided keys; bookkeeping at depth skipped; secret redacted; the no-identical-before/after invariant
  tested with a truncation collision).
- No raw id at depth: `secondaryInput` with a source UUID (named and unnamed), a panel-create `after.config.outputId`
  UUID (named), a `controls[]` item with an `id`; each asserts the UUID is absent.
- Inert fields: one test per review (dashboard, combined) setting all nine inert panel fields, asserting none appears.
- Binding status: dashboard review with `outputsStatus` loading/idle/failed shows no "not found"; `succeeded` with a
  missing id shows it; the page dispatches `fetchAllOutputs` once when idle and not when already loaded.
- `ReviewDetails.test.tsx`: collapsed = region absent from DOM; click and keyboard (Enter/Space) toggle;
  `aria-expanded`/`aria-controls`; ids present in the expanded JSON; a `password` reads `***`.
  `ReviewDetails.css.test.ts`: `expectTapExpander`.
- Per surface (`ProposalReview.test.tsx`, `CombinedProposalReview.test.tsx`, `PipelineProposalReview.test.tsx` /
  summary, `PatchSetReview.test.tsx`): default-view `textContent` contains the names and plain labels and contains
  NONE of the fixture's UUIDs, `createdAt`/`updatedAt` values, "Mapping", `{"`; Show details reveals them; the
  background note stays; patch update shows "Config › Chart type" with "bar" and "line"; the conflict banner names
  without ids. Existing assertions pinning the Mapping row or raw JSON are updated (intended behaviour change), and
  each such update is listed in the executor's report.
- e2e `e2e/hel2042-proposal-review-summary.spec.ts` at 390 and 1280 px, light and dark, one test per proposal kind
  (keep it fast: per-test users only if the request budget needs it). No model call: dashboard, pipeline and combined
  reviews are reached through the REAL assistant handoff ("Review proposal" in a route-stubbed transcript, as
  `e2e/support/hel2039-chat-latest.ts`/`hel2041-tool-steps.ts` do), with the command palette never opened so the
  store is not warmed, and with proposals that bind THIS run's real seeded Output/source ids, so naming on the path
  users take is proven against the real backend; the patch-set review
  uses a patch set built from this run's REAL seeded dashboard/panel ids (as `e2e/hel2032-refine-in-ask-dialog.spec.ts`
  does) so its preview runs against the real backend (the seam). Each asserts: visible text has the names and none of
  the ids/timestamps/"Mapping"; "Show details" opens by keyboard and shows the ids; no horizontal page overflow at
  390px; screenshots to `evidencePath("HEL-2042", ...)`.
- Mutations (each red, then reverted, recorded in `mutations.txt`): (a) restore the Mapping row; (b) drop the name
  index (pass `EMPTY_NAME_INDEX`) and print the id fallback; (c) mount the details region while collapsed; (d) remove
  `redactSecrets` from `ReviewDetails`; (e) make `changedFieldPaths` shallow; (f) remove the bookkeeping filter
  from `summaryFields`; (g) treat reference keys as bookkeeping (a rebinding disappears); (h) drop one field from
  `INERT_PROPOSAL_PANEL_FIELDS`; (i) let `bindingIssue` claim "not found" while loading; (j) remove the
  no-identical-before/after fallback.

## Planner Notes

- Design gate round 3 CONFIRM (skeptic-design-3.md). Its non-blocking notes are adopted: a passthrough
  `config.outputId` is inert (the flat `outputId` wins) and is omitted like the bound `outputId`, pinned by a test;
  the pipeline summary seeds its index with the proposal's step client ids so a lane `secondaryInput.stepId` reads
  the same "step s2" label as the rejoin line; the layout wording's 1-based offset of 0-based `x`/`y` is pinned in the
  `ProposalReview` test; new formatter cases go in a sibling test file (`resourceNames.test.ts` is 372 lines).
- Design gate round 1 (skeptic-design-1.md, REFUTE) CR1-CR5 addressed: inert set of nine + config passthrough (D3);
  Context corrected, names loaded on the real path, no false "not found" (D2a/D2b); references never dropped as noise
  (D1); readable nested shapes and the no-identical-rows invariant (D1); `describeCreate` no longer prints a step id
  (D5). Non-blocking: page test stores will need the extra reducers (listed in the executor report); e2e matrix kept
  at 2 widths x 2 themes as the driver brief requires, folded so each test covers one kind across the theme loop only
  if its runtime needs it.

- Self-approved: HEL-1547 resolved as "drop the row" (the other option, showing the Output's own mapping, needs a
  fetch the review pages do not make and would only restate the Output's own page); component location
  `features/proposals/ui/ReviewDetails.tsx`; the wording above.
- The panel-level inert fields (`fieldMapping`, `aggregation`, `label`, `unit`) are still sent on apply unchanged;
  only their display is removed.
