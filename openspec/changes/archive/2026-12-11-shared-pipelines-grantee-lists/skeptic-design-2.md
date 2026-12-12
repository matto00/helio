## Skeptic Report — design gate (round 2, skeptic-design-2.md)

I reviewed at HEAD f9aafc47f890c1d615fb92e3d31f62ce626b7114. The change dir is untracked, so I reviewed it as files on disk. I checked each claim against code on that HEAD.

### What I verified (with evidence)

**Scope**
- The ticket AC still mentions sources. Sources were split out by owner ruling: escalation e4a81c `split-pipelines-first`, recorded in the workflow-state.md comment and in C1. I did not count missing source sharing against the change.

**D1: a new read is required**
- `PipelineRepository.listSummaries` (:155) is owner-filtered on `withUserContext`. It feeds server callers.
- A sibling read keeps C2 intact.

**D2 step 1: the app-pool access decision**
- V39 `helio_can_access_pipeline` admits:
  - the owner, or
  - any row where `resource_permissions.resource_type='pipeline' AND grantee_id = caller`. Role is not checked.
- V16 makes `role` `viewer`/`editor` only, with `UNIQUE (resource_type, resource_id, grantee_id)`.
  - Public grants have `grantee_id IS NULL`. The planned `grantee_id = caller` filter excludes them, so a public pipeline grant never lists.
- `resource_permissions_pipeline_select` (V39 :104-120) shows a grantee their own row.
- Step 1's LEFT JOIN on the app pool is therefore well-formed and yields one row per pipeline.
- The precedent `DashboardRepository.findAllVisiblePaged` (:160-177) has the identical shape: joinLeft on the caller's grant with `role.inSet`, `ownerId === uid || grant.isDefined`, `withUserContext`, role `owner` when the caller owns it.

**D2 step 2: privileged, exact ids only**
- `findSummaryByIdShared` (:108-118) already runs `summaryQuery` + `rootsByPipelineId` on `withSystemContext` for any named grantee.
  - It is authorized by `PipelineLookupOps.findByIdShared` (:58-77): owner, or the caller's grant row read on the user context.
- `PipelineService.findSummaryById` (:102) serves this on `GET /api/pipelines/:id` through the same `toSummaryResponse`.
- The list therefore exposes no field a grantee cannot already read one id at a time:
  - `ownerId`, roots and source names, last-run counts and `tag`;
  - nothing about other grantees (the summary carries no grant data).

**D3: wire shape**
- `PipelineSummaryResponse` (PipelineProtocol.scala:124) has 14 fields with `jsonFormat14` (:203). A 15th optional field is within spray limits.
- `PatchSetUndoRestorers:90` and `PatchSetUndoConflictCheck:213` `convertTo` journaled JSON. An optional field with a `None` default stays read-compatible.
- The `include` 400 style matches `DashboardRoutes.scala:35-43`.

**D6: harness and mutations**
- `ResourceFolderRlsSpec` (129 lines) builds `DbContext(appDb as rls_app NOSUPERUSER NOBYPASSRLS, privDb as helio_privileged)` and asserts the role flags.
  - `pipelines` is not owned by `rls_app`, so `pipelines_select` applies.
  - Step 2 runs on `privDb`.
  - Its seed has no roots or sources, and D6 now states both must be seeded.
- The mutation plan meets C4:
  - (a) drop the predicate: red on the superuser route spec through the stranger case.
  - (b) drop the predicate and move step 1 to the system pool: red on the RLS harness.
  - (c) role swap: red on both.
  - (d) step 2 widened: red on both.
- The round-1 CR1 is resolved.

**Folder list assignment path**
- `ResourceFolderRepository.list` filters `a.owner_id = caller` and JOINs `pipelines` on `withUserContext`. So:
  - the owner's folders and filings never reach a grantee, by explicit predicate in every environment;
  - a revoked filing drops only under RLS.
- D6 and task 4.2 now confine that claim to the RLS harness and keep it out of the e2e (CR3 resolved).
- The base spec's "A revoked grant hides the filing" is pre-existing HEL-2035 behaviour.
- Moves admit grantees through `ResourceFolderService.canSee` (:80-83, `accessChecker.requireAccess("pipeline", ...)`).
- Client grouping (`useResourceFolders.folderOf`) is item-driven. A stale dev assignment for a pipeline not in `items` is not counted or rendered.

**D4: client readers (my own grep of `state.pipelines`)**

| Reader | What it does | Planned handling |
|---|---|---|
| `usePickerSelection.ts:78,139-153` | Picker / breadcrumb | Keeps all items with a "Shared" subtitle (D4 exception, task 3.3a, spec scenario). CR2 resolved. |
| `ResourceContextList.tsx:68,103` | Side list, all items | Renders all, marker added (3.5). |
| `PipelinesPage.tsx:33` | Overview, all items | Renders all. |
| `useOutputPickerData:51` | | Switches to owned-only, as D4 lists. |
| `useOnboardingHost:44` | | Switches to owned-only, as D4 lists. |
| `OnboardingChecklist:69` | | Switches to owned-only, as D4 lists. |
| `useResourceSearchActions:136` | | Switches to owned-only, as D4 lists. |
| `useRecentPaletteActions:73` | | Switches to owned-only, as D4 lists. |
| `RecentVisitsRouteObserver:40` | | Switches to owned-only, as D4 lists. |
| `recentVisitsListeners:124` | | Switches to owned-only, as D4 lists. |
| `usePipelineOwnPipeline.ts:29` | Reads only `currentPipeline`/run/update singletons, never `items` | Unaffected; not listed in D4. |
| `AskAnswerCard.tsx:46` | Looks up a name by id | Keeping all is fine (D4's "look up by id" carve-out); not listed in D4. |
| `usePipelineOwnership.ts:43` | Compares the item's `ownerId` with the user | Shared items make it more accurate, never less. |
| `useResourceIndexing:30` | Reads status only | Unaffected. |
| `App.tsx:82` | Reads `createModalOpen` only | Unaffected. |

- `D4`'s "at least" plus task 3.3's grep-and-list cover the two readers it does not name.

**D5 and fail-closed role**
- `PipelineListTable.tsx:185` derives `isOwner` from `ownerId`. Share is already gated on it (:244). Delete is unconditional (:253). Move is gated on `folderRow.canMove`.
- Hiding Share and Delete on shared rows is the right minimal change.
- `SourcesCell` (:64-75) renders root source names as plain text, not links, so a grantee is never handed a dead `/sources/:id` link.
- `failClosedRoleGuard.test.ts` bans `isOwner = true` style defaults and undefaulted optional role props. D5's "role derived, never `isOwner?`" complies.
- D4's `pipelineAccessRole` has no "missing ownerId means owner" escape. It is stricter than `dashboardAccessRole` (dashboardAccess.ts), which is correct for a fail-closed rule.

**D7: seam and contract**
- `normalizePipelineSummary` is module-private (pipelinesThunks.ts:49). D4 now says export it or test it through the thunk.
- There is no OpenAPI file. The contract is `schemas/pipelines/pipeline-summary.schema.json` (task 2.4).

**MCP**
- Default mode adds `accessRole: "owner"`. helio-mcp `list_pipelines` non-lean passes items through (`tools/readLists.ts:100-108`), so they gain one small field.
- `contextBuild.ts:200-208` projects named fields and is unaffected.
- The proposal discloses this ("it only gains `accessRole`").

**File length (soft ~400)**

| File | Lines now | After this change |
|---|---|---|
| `PipelineService.scala` | 371 | About 380 with a short sibling method. |
| `PipelineRepository.scala` | 275 | — |
| `ResourceContextList.tsx` | 301 | — |
| `PipelineListTable.tsx` | 289 | — |
| `usePickerSelection.ts` | 197 | — |

None should pass 400 from the planned additions.

**Spec delta**
- The MODIFIED header "Folders on the sources, pipelines and connectors overview pages" matches `openspec/specs/resource-folders/spec.md:70` exactly.
- The block restates every scenario and replaces the superseded "no row" scenario.

### Verdict: CONFIRM

The plan has no placeholders and no contradictions between proposal, design, tasks and specs. Every AC within the ruled scope maps to a task. All three round-1 change requests are addressed in the artifacts.

### Non-blocking notes
- **Task 1.1 red evidence must be an assertion failure, not a compile failure.** On main, an RLS spec calling a not-yet-existing `listVisibleSummaries` fails to compile, which proves nothing. Make the red run go through the route (`GET /api/pipelines?include=shared` on main returns owner-only, so a shared-item assertion goes red). Alternatively, commit the RLS spec against a stub that returns the owner-only list.
- **The stranger case belongs in the ordinary route spec.** Mutation (a) is caught only by a superuser (BYPASSRLS) route/repository spec that seeds another user's pipeline. State that case explicitly in task 2.3.
- **The client never refetches a loaded list.** `fetchPipelines` has a `condition` that skips once `status === "succeeded"` (pipelinesThunks.ts:79-82). The e2e revoke step (4.2) therefore needs a reload, or a fresh page, before asserting the row is gone. The same holds for "disappears from the grantee's lists" in the UI generally.
- **Fixtures without `ownerId` will flip to viewer.** Existing component tests that build `PipelineSummary` fixtures without `ownerId` will be treated as viewer under the strict `pipelineAccessRole` and lose Delete. Fix those fixtures by adding `ownerId`/`accessRole`. Per "fixture change is a symptom", say in the PR why each fixture edit is a fixture gap and not a behaviour regression.
- **Unused service function.** `pipelineService.ts:41` `fetchPipelines()` also calls `getPipelines()`, contrary to round 1's "exactly one caller" claim. No non-test code imports it, so it is inert. Deleting it, or noting it, avoids a future owned-only surprise.
- **Two role helpers.** A `PipelineCallerRole` / `selectPipelineCallerRole` already exists (`useSourceSampleAccess.ts:44`, from analyze `callerRole`). Name the new `pipelineAccessRole` so the two are not confused, or reuse the type.
- **Planner query cost, as in the precedent.** Step 1's `owner_id = caller OR grant` cannot use the owner index alone, so `pipelines_select` (a plpgsql function) is evaluated across candidate rows. This is the same shape as `findAllVisiblePaged`, which was accepted for dashboards. It is noted only so the executor does not micro-optimise it into a system-pool read, which would be mutation (b).
- **Spec wording.** The resource-folders scenario "A grantee files a shared pipeline through the API only" now also asserts a UI row, and its parenthetical cites a ticket id inside a spec. Consider renaming the scenario to "... through the API" and dropping the ticket reference.
