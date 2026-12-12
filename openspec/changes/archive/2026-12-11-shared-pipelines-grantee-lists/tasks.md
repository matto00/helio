## Standing Constraints

- [C1] Scope is pipelines only: no source sharing, no source-list change, no `data_sources` policy or migration (HEL-2092).
- [C2] `GET /api/pipelines` without `include=shared`, `PipelineRepository.listSummaries` and its server callers stay owner-only.
- [C3] Every access claim (owner, viewer, editor, revoked, stranger) is proven on a NOSUPERUSER NOBYPASSRLS harness.
- [C4] Every recorded mutation is failable on the harness it runs on (predicate and RLS are redundant guards); a claim only RLS enforces (revoked filing hidden) is proven only on the RLS harness.

## 1. Red first

- [x] 1.1 Write the RLS spec (design D6) and the route/seam specs failing on main; commit the red run as .txt evidence

### Backend

## 2. Backend list read

- [x] 2.1 Add `listVisibleSummaries(user, tag)` per design D2 (step 1 app pool + RLS, step 2 privileged by exact ids); RLS spec green
- [x] 2.2 Add `accessRole` to `PipelineSummaryResponse` and its JSON format; absent on non-list routes; existing protocol specs green
- [x] 2.3 `PipelineService.listSummaries`-sibling for the visible list; `GET /api/pipelines` parses `include` (`shared` or 400) and sets `accessRole`; route spec green
- [x] 2.4 Update `schemas/pipelines/pipeline-summary.schema.json` (`accessRole` enum); schema-drift check green
- [x] 2.5 Seam spec writes `shared-test-fixtures/pipeline-list/shared-list-response.json` from the real route; seam spec green

### Frontend

## 3. Client list and role

- [x] 3.1 `getPipelines()` sends `include=shared`; `PipelineSummary.accessRole`; normalisation keeps it; contract test reads the seam fixture
- [x] 3.2 Add `pipelineAccessRole` (fail-closed) and `selectOwnedPipelines`; unit tests for owner, editor, viewer, missing role
- [x] 3.3 Grep every reader of `state.pipelines.items`; switch each non-list reader except `usePickerSelection` to `selectOwnedPipelines` (list them in the PR); jest per reader
- [x] 3.3a `usePickerSelection` keeps all pipelines and subtitles shared ones "Shared" via `pipelineAccessRole`; jest for breadcrumb name and phone sheet subtitle
- [x] 3.4 `PipelineListTable`: "Shared" marker and "(Shared)" name, hide Share and Delete on shared rows, keep Move to and drag; jest + `failClosedRoleGuard` green
- [x] 3.5 `ResourceContextList` (pipeline kind): "Shared" marker on shared rows, Move to and drag kept; jest green
- [x] 3.6 Marker styling reuses the dashboard badge tokens per DESIGN.md; checked in both themes at 1280 and 390 px

### Tests

## 4. Verification

- [x] 4.1 RLS spec (both users seeded with a source and root): owner, viewer, editor, revoked, stranger for the list and `GET /api/pipeline-folders`; owner folder ids/names never in grantee responses; grantee filing leaves owner filing and pipeline row unchanged; mutations (a)-(d) of design D6 each red on its own harness
- [x] 4.2 Rewrite `e2e/hel2035-resource-folders.spec.ts` grantee case: shared row visible and marked, Move to and drag file it, reload keeps it, revoke removes the row from overview and context list (not asserted on folder assignments)
- [x] 4.3 Full backend shards touching pipelines/folders/RLS green under `nice -n 19 sbt -J-Xmx3g`; frontend jest, lint, typecheck green
- [x] 4.4 UI screenshots of the shared marker, Move to and the phone picker sheet in light and dark themes against the running app saved as evidence

## 5. Folded-in follow-ups (owner triage)

- [x] 5.1 Shared pill parity, one route stated in the PR: EITHER add `.pipeline-list-table__shared-badge` to the HEL-1782 parity test (`DashboardChipRow.css.test.ts`) with `display`/`vertical-align` declared layout-exempt like `margin`/`flex-shrink` (or moved to a separate rule), and a recorded red mutation of a COMPARED visual declaration (e.g. `background` or `font-size`); OR render the pipeline row with the existing `.dashboard-list__shared-badge` (or one extracted class used by every badge), no duplicate left in `PipelineListTable.css`, and `PipelineListTable.folders.test.tsx:151`'s selector updated to follow it
- [x] 5.2 Fix the `PipelineSharedListSeamSpec` doc comment to name `pipelineService.sharedList.test.ts`
- [x] 5.3a `SharedPipelineSeeds.pipeline` mints a root id different from the pipeline id and exposes it to the caller (returned, or read from `pipeline_roots`)
- [x] 5.3b The seam spec's `ids` map gives each root its own placeholder (e.g. `{{ROOT_EDITOR}}`); the regenerated fixture compares equal on a second run without `HEL2077_WRITE_FIXTURE`
- [x] 5.3c `pipelineService.sharedList.test.ts` asserts through `getPipelines` + `normalizePipelineSummary` that each item's `roots[0].id` equals its fixture root placeholder and differs from the item `id`
- [x] 5.3d Record red with a mutation in CLIENT PRODUCTION code (e.g. `normalizePipelineSummary` rewriting `roots[].id` to `wire.id`), never in the test or fixture
- [x] 5.4 Remove the unused service function `fetchPipelines()` from `pipelineService.ts` and only the `fetchPipelines: jest.fn()` keys in mocks of `services/pipelineService`; leave the `fetchPipelines` thunk and its mocks alone; typecheck, lint and jest green
