## Context

See proposal.md (Why). Ground truth on main f9aafc47f (`.concertino/runs/HEL-2077/evidence/access-model-findings.md`):

- `PipelineRepository.listSummaries` (:155) filters `ownerId === caller` on the app pool (`withUserContext`).
  `summaryQuery` (:56) INNER-joins `pipeline_roots` (position 0) and `data_sources`; `data_sources_owner` (V35) is
  owner-only, so a grantee's shared pipeline would vanish from that join on the user context.
- `pipelines_select` (V39 `helio_can_access_pipeline`) and `resource_permissions_pipeline_select` (V39 :104) are
  sharing-aware: a grantee sees the shared pipeline row and their own grant row on the app pool.
- `findSummaryByIdShared` (:108) already serves a grantee the summary, root ids and root source names via the
  privileged pool after `findByIdShared` authorizes. Listing shared pipelines therefore exposes no field a grantee
  cannot already read one pipeline at a time.
- Precedent: `DashboardRepository.findAllVisiblePaged` (:159, HEL-1773) and `GET /api/dashboards?include=shared`
  with per-item `accessRole`; client marker `dashboard-list__shared-badge` (`DashboardListRow.tsx:132`).
- Folders: `ResourceFolderRepository.list` joins the item table on the app pool, so pipeline filings already follow
  `pipelines_select`; moves already admit grantees (`ResourceFolderService.canSee`).

## Goals / Non-Goals

Goals: the specs in `specs/`. Non-goals (design level): no migration, no change to any non-list pipeline route, no
change to `listSummaries` or its server callers (`WorkspaceContextService`, `WorkspaceSearchService`,
`contextStepsForOwner`, `PipelineContextAnalyzeReads`), no helio-mcp change.

## Decisions

### D1. A new read, not a widened `listSummaries`
Add `PipelineRepository.listVisibleSummaries(user, tag): Future[Vector[(PipelineSummary, String)]]`; leave
`listSummaries` untouched. Alternative (widen `listSummaries`) rejected: seven server callers assume owned ids and feed
them to `*InternalBatch` reads; widening would leak shared step configs into workspace context and assistant search.

### D2. Two reads, each on a named pool
1. **App pool, caller's user context** (RLS enforced): `pipelines` LEFT JOIN `resource_permissions` filtered to
   `resource_type = 'pipeline' AND grantee_id = caller AND role IN ('viewer','editor')`, kept where
   `owner_id = caller OR grant present`, plus the optional tag. Yields `(id, role)`; `owner` when `owner_id = caller`.
   No join to `data_sources` here. One row per pipeline (unique `(resource_type, resource_id, grantee_id)`).
2. **Privileged pool** (`withSystemContext`), only for the exact id set step 1 returned in the same request:
   `summaryQuery(pipelinesTable.filter(_.id inSet ids))` + `rootsByPipelineId(ids)` — the read `findSummaryByIdShared`
   already performs per id. An empty set skips step 2.
Rationale: step 1 is the access decision and runs under RLS, so revocation and stranger cases are decided by the
database policy on every request; step 2 cannot widen the set. Alternative (`helio_can_access_pipeline` per row in one
system-pool query) rejected: the access decision would run on a BYPASSRLS pool.

### D3. Wire shape
`PipelineSummaryResponse` gains `accessRole: Option[String]`, set on every item of `GET /api/pipelines` (both modes;
`owner` in the default mode) and absent on every other route (single read, create, rename, patch-set projections).
`include` accepts only `shared`; any other value is `400` (same check style as the dashboards route). Sort
`updatedAt` desc on the merged result. Schema `pipeline-summary.schema.json` adds optional
`accessRole: enum [owner, editor, viewer]`.

### D4. Client: one slice, owned-only selector for every other reader
`getPipelines()` sends `include=shared`; `PipelineSummary` gains `accessRole?`. Add `pipelineAccessRole(p, userId)`
(server `accessRole` first; else `ownerId === userId ? owner : viewer`, fail-closed) and `selectOwnedPipelines`. The
Pipelines page and `ResourceContextList` (pipeline kind) render all items; every other reader of `state.pipelines.items`
(the executor enumerates them by grep and lists them in tasks evidence: at least `useOutputPickerData`,
`useOnboardingHost`, `OnboardingChecklist`, `useResourceSearchActions`, `useRecentPaletteActions`,
`RecentVisitsRouteObserver`, `recentVisitsListeners`) switches to `selectOwnedPipelines`, so their behaviour is
unchanged. A reader that looks a pipeline up by id to open it may keep all items; each such choice is stated in the
PR. Exception: `usePickerSelection` (phone picker sheet and desktop breadcrumb) keeps ALL pipelines and subtitles a
shared one "Shared" through `pipelineAccessRole`, mirroring its dashboard branch (`usePickerSelection.ts:104`);
otherwise a grantee who opens a shared pipeline from the side list gets no breadcrumb name and the phone sheet omits
it. Shared pipelines show no next-run time in the side list, because schedules stay owner-only (stated in the PR).
`normalizePipelineSummary` is exported (or tested through the thunk) for the seam contract test.

### D5. Row actions and marker
Shared rows: "Shared" marker reusing the dashboard badge look (shared CSS token, both themes), accessible name
"<name> (Shared)"; Share and Delete hidden (today Delete renders on every row and 404s for a grantee); Move to and
drag kept. New props comply with `failClosedRoleGuard` (role derived, never an optional `isOwner?` defaulting true).

### D6. Proof on an RLS-enforcing harness
A new spec on the `ResourceFolderRlsSpec` pattern (NOSUPERUSER NOBYPASSRLS app role, tables owned by a separate role so
FORCE RLS applies, role flags asserted) drives the real repository/service: owner, viewer grantee, editor grantee,
revoked grantee and stranger, for both the list and `GET /api/pipeline-folders` assignments, plus "owner's folder ids
and names never appear in grantee responses" and "grantee filing leaves the owner's filing and the pipeline row
unchanged". It seeds a data source and root for BOTH users, because step 2 inner-joins them.

Step 1 has two guards on purpose: the explicit `owner_id = caller OR grant present` predicate and the RLS policy.
On the RLS harness either alone gives the same answer, so a mutation of only one cannot go red there. In dev and CI the
database role bypasses RLS, so the predicate is the only guard and is mandatory. Mutations recorded red, each on the
harness that can catch it: (a) drop the predicate, caught by the ordinary (BYPASSRLS) route/repository spec as a
stranger seeing the pipeline; (b) drop the predicate AND run step 1 on the system pool, caught by the RLS spec;
(c) swap the role mapping, caught by both; (d) let step 2 read ids step 1 did not return (e.g. all of the caller's
grant-less candidates), caught by the stranger case.

"A revoked grant drops the filing from `GET /api/pipeline-folders`" is enforced only by RLS (the folder list joins
`pipelines` under the caller's context); in dev and CI the stale assignment is still returned. That claim is
therefore proven only on the RLS harness. The e2e revoke step asserts the row disappears from the overview and the
context list (the list read has the explicit predicate), never the folder assignments.

### D7. Seam
New `shared-test-fixtures/pipeline-list/shared-list-response.json` written by a seam spec from the real route
(owner + viewer + editor items, placeholders for ids/timestamps) and read by a client contract test through
`normalizePipelineSummary`.

## Risks / Trade-offs

- [Step 2 reads owner source names on the privileged pool] → identical exposure to `findSummaryByIdShared` today;
  ids are restricted to the step-1 set of the same request.
- [A grant revoked between step 1 and step 2] → that one response may still list it; the next request drops it
  (same window as every authorize-then-read path).
- [Client readers silently start seeing shared items] → D4 owned-only selector plus a jest test per switched reader.
- [`hel2035-resource-folders.spec.ts` grantee assertion (:295) now wrong] → rewritten to the new behaviour.

## Migration Plan

No migration. Additive optional response field; default list unchanged. Rollback: revert the PR.

## Planner Notes

- Self-approved: `include=shared` + `accessRole` mirrors HEL-1773; default list callers untouched.
- Owner rulings (escalation HEL-2077-1797045540866-e4a81c): sources out of scope, now HEL-2092 (`split-pipelines-first`).
- Self-approved: no command-palette, MCP or workspace-context listing of shared pipelines (behaviour-preserving).
