## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Scope: only the folded-in follow-ups (ticket.md "## Folded-in scope", proposal.md's last What Changes bullet,
tasks.md 5.1-5.4). Reviewed at HEAD 65cc292a44a387c987f8514c19e6ef8750127485.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/shared-items-grantee-lists/HEL-2077`.
- Ticket, proposal and tasks agree on the three folded items. The four items filed separately (HEL-2094..2097) appear in
  no task. Sources stay out of scope (C1). None of 5.1-5.4 touches production backend code, `listSummaries` (C2) or the
  RLS harness claims (C3/C4).
- **5.4 (dead code): the claim holds.** `frontend/src/features/pipelines/services/pipelineService.ts:45` `fetchPipelines()`
  has no non-test importer. Every `fetchPipelines` import outside tests resolves to the Redux thunk
  (`state/pipelinesThunks.ts:58`, re-exported by `pipelinesSlice.ts:11,28`). Every namespace import
  (`import * as pipelineService`) is in a test file. The service function's only remaining references are mock-factory
  keys such as `test/PipelineDetailPageMockFactories.ts:5` `fetchPipelines: jest.fn()`.
- **5.2 (doc comment): the claim holds.** `PipelineSharedListSeamSpec.scala:14` names `pipelinesThunks.test.ts`, which
  does not exist. The only client reader of `shared-list-response.json` is
  `frontend/src/features/pipelines/services/pipelineService.sharedList.test.ts`.
- **5.3 (root ids): the premise holds, but the task as written does not catch the swap.**
  - `SharedPipelineSeeds.scala:24` inserts `pipeline_roots (id, pipeline_id, ...) VALUES ($pid, $pid, ...)`, so the
    committed fixture carries `"id": "{{PIPELINE_EDITOR}}"` both as the item id and as `roots[0].id` (and the same for
    the viewer and owner items).
  - `pipelineService.sharedList.test.ts` asserts only names, `accessRole`, `pipelineListRole`, `isSharedPipeline` and
    null last-run fields. **It never reads `roots[].id`.** Distinct root ids in the fixture would therefore change
    nothing on the client side, because no client assertion compares them.
  - `normalizePipelineSummary` (`pipelinesThunks.ts:49-56`) spreads `wire` unchanged, so the list path has no client
    code where the swap could happen unless a mutation introduces it there.
  - The server half's `ids` map (`PipelineSharedListSeamSpec.scala:31-32`) has placeholders only for pipeline, user and
    source ids. If the seeds mint random root UUIDs, those UUIDs leak verbatim into the fixture. The fixture write and
    the comparison then pass in the run that writes the file and fail on every later run. The task does not say to add
    root placeholders, and `Seeds.pipeline` does not return the root id.
  - `PipelineSharedListRlsRoutesSpec` uses the seeds but checks only the size of `roots` (line 62), so distinct root
    ids do not break it.
- **5.1 (pill parity): achievable, but underspecified.** The HEL-1782 parity test (`DashboardChipRow.css.test.ts`,
  "the Shared badge declarations") compares declaration sets and filters out only `flex-shrink*` and `margin*`.
  `.pipeline-list-table__shared-badge` (`PipelineListTable.css:125-138`) also declares `display: inline-block` and
  `vertical-align: middle`, which the other three badges do not. Adding the badge to the parity test as-is fails
  straight away. The task does not say whether those two layout declarations should be exempted in the filter or moved
  into a separate rule. It also does not name which declaration to mutate. Mutating `margin-left` (filtered out) would
  leave the test green and would prove nothing.

### Verdict: REFUTE

### Change Requests

1. **tasks.md 5.3: specify the assertion, the placeholders and where the mutation goes, so the root/pipeline swap is
   actually catchable.** Revise 5.3 to require all of the following:
   (a) `SharedPipelineSeeds.pipeline` mints a root id different from the pipeline id and makes it available to the
   caller (return it, or have the seam spec read `pipeline_roots`).
   (b) The seam spec's `ids` map adds a distinct placeholder per root (for example `{{ROOT_EDITOR}}`). The regenerated
   fixture must then compare equal on a second run without `HEL2077_WRITE_FIXTURE`.
   (c) `pipelineService.sharedList.test.ts` asserts, through `getPipelines` + `normalizePipelineSummary`, that each
   item's `roots[0].id` equals its fixture root placeholder and differs from the item `id`.
   (d) The recorded red mutation lives in **client production code**, for example `normalizePipelineSummary` rewriting
   `roots[].id` to `wire.id`, or the reverse. It must not be an edit to the test or the fixture. Today's test stays
   green under that mutation, which is the whole defect.
2. **tasks.md 5.1: say how the two extra declarations are handled and which declaration the mutation targets.** If the
   badge joins the parity test, state that `display` and `vertical-align` are layout-exempt like `margin`/`flex-shrink`,
   or that they move into a separate rule. Require the red mutation to hit a compared visual declaration (for example
   `background` or `font-size`), not a filtered one. If the "one shared pill class" route is chosen instead, require the
   pipeline row to render the existing `.dashboard-list__shared-badge` class (or an extracted shared class used by all
   badges) with no duplicate copy left in `PipelineListTable.css`, and require the existing
   `PipelineListTable.folders.test.tsx:151` selector to follow it.

### Non-blocking notes

- 5.4: the thunk `fetchPipelines` has the same name as the dead service function and is used everywhere. "Its test
  references" should be read narrowly as the `fetchPipelines: jest.fn()` keys inside mocks of `services/pipelineService`
  only. Leave the thunk and mocks of `pipelinesSlice`/`pipelinesThunks` alone. The `App.navigation.test.tsx:282` comment
  refers to the thunk.
- 5.2 is fully specified as written.
