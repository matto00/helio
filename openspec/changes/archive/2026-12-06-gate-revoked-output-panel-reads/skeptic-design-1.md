## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 74500902eeabe44a9c37c364fdc9b545434f459a (change dir untracked; artifacts read from the worktree).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/revoked-editor-output-access/HEL-1863`.
- Owner rulings: `.concertino/runs/HEL-1863/events.jsonl` line 5, `escalation.answered`, id `HEL-1863-1796589911895-79079a`,
  `sub_answers ["a-read-time-gate","editor-only","include-pipeline-check"]`, `answer_source: human`. The design implements
  all three in D1/D2 and the spec's first requirement. Not re-litigated.
- (a) Read-path enumeration. `grep findByIdInternal|findByIdsInternal` over `backend/src/main`, plus `grep output_id` and
  `JOIN outputs`. Dashboard/panel-scoped Output reads found: `PublicPanelOutputResolver.scala:35` (feeds
  filter-capabilities, distinct-values, output-meta, provenance, history, insight: confirmed each resolver calls
  `panelOutput.resolvePanelOutput`), `PublicPanelRowsResolver.scala:62`, `PublicPanelListResolver.scala:43,63`,
  `DashboardPanelStatusService.scala:56`, `DashboardChangesRepository.scala:39-47` (system context), `AskAccess.scala:62`.
  This matches the design's list exactly. Checked and excluded: dashboard export (`DashboardSnapshotRoutes` ->
  `exportSnapshot`, panel config only, no data), `DashboardRepository.pipelineFedDashboardIds` (no outputs join, no
  data), workspace assistant `get_resource` (`PanelCapabilityService.getCapabilities` uses `findByIdOwned`, caller-owned),
  `OutputFilteredMetric.compute` (reads the same Output's config only), `InsightRenderService` (Output/pipeline scope, not a
  panel read). No missed backend path found.
- (b) SQL predicate. `resource_permissions` (V16): `resource_id TEXT`, `grantee_id UUID NULL`, `role IN
  ('viewer','editor')`; `outputs.id`/`pipeline_id` TEXT, `owner_id` UUID (V94); dashboards.id TEXT (V150 compares it to a
  text param). Pipeline grants use `resource_type = 'pipeline'` (V39 lines 57-148, `ApiRoutesCoreWiring.scala:123`);
  dashboard `'dashboard'`. `role = 'editor' AND grantee_id = o.owner_id` can never match a NULL (public) grantee. Owner
  clauses `o.owner_id = d.owner_id` / `= p.owner_id` are right. Predicate is correct (sketch omits the `dashboards d`
  join it references; trivial).
- (c) Wire shape. `schemas/panels/panel.schema.json` is the shared response schema (`additionalProperties: false`, has
  `dataAsOf`), referenced by `public-panel-list-response`, batch create/update responses; `PanelResponse` is
  `jsonFormat12` (`PanelProtocol.scala:246`). Adding an optional key fits. BUT the write-rejection premise is false, see CR1.
- (d) Client plan. `replacePanelFromServer` (`panelsSliceState.ts:90-95`) replaces a panel wholesale on every write
  response (`panelsLifecycleCases.ts:72-122`, incl. the `updatePanelsBatch` auto-save). `useDashboardMeta.ts:49-63`
  fetches `fetchOutputMeta` for every `feedingOutputIds(panels)` (`dashboardMeta.ts:36-48`, no exclusion), mounted by
  `DashboardMetaRow.tsx:100` and `DashboardRefreshLine.tsx:88`, outside any panel body. `usePanelDetailData.ts` mounts
  `usePanelData`/`useOutputMeta` for the detail modal. See CR2.
- (e) Proof plan. `DashboardGrantFixture` (non-BYPASSRLS app pool precedent) exists and already has a public-grant helper
  (line 58). See CR3.
- (f) File sizes: `PanelCardBody.tsx` 374, `PanelCard.tsx` 353, `PanelProtocol.scala` 349, `PublicDashboardRoutes.scala`
  265, `PublicPanelRowsResolver.scala` 156. The first two are the likely growth points for D4.

### Verdict: REFUTE

### Change Requests

1. **D3 / spec "rejected on any write" / task 1.9 rest on a false premise.** Panel writes do NOT have closed top-level
   key sets: `CreatePanelRequest` is `jsonFormat5` (`PanelProtocol.scala:252`, spray ignores unknown keys), and
   `updatePanelRequestFormat.read` / `panelBatchItemFormat.read` (`PanelProtocol.scala:268-302`) read only named keys and
   silently drop the rest. A test that "pins rejection" will fail on main. Decide and write down one of: (a) the field is
   ignored on writes and can never be persisted (no domain field), pinned by a test that a PATCH/create/batch carrying
   `outputAccess` stores nothing and the next list still reflects live standing; or (b) actually close those request
   formats (larger blast radius: any client echoing a panel object into a PATCH breaks; would need its own justification).
   Align spec.md ("rejected on any write"), D3 and task 1.9 with the choice.

2. **D4 does not prevent every data request for a removed panel.** Required additions:
   a. Write responses drop the marker: `replacePanelFromServer` swaps in the write response (`PanelResponse` from
      PATCH/batch, no `outputAccess`), so renaming a removed panel, changing its appearance/controls, or the 30 s
      `updatePanelsBatch` auto-save flips it back to the live body, which mounts the data hooks and issues rows/meta/etc.
      requests (and shows an empty/404 state instead of "Access removed"). Specify how the marker survives: carry the
      read-time `outputAccess` across `replacePanelFromServer` until the next list read, or have the write responses compute
      it. Add a jest case: removed panel -> title PATCH fulfilled -> still removed, no data request.
   b. Dashboard-level fetchers outside the panel body: `useDashboardMeta` (via `DashboardMetaRow`, `DashboardRefreshLine`)
      calls `fetchOutputMeta` for every id from `feedingOutputIds`, which does not exclude removed panels. Name it in D4
      (e.g. `feedingOutputIds` skips `outputAccess === "removed"`) and cover it in task 4.5's "no data request" test.
   c. Other panel entry points that mount data hooks: the detail modal (`usePanelDetailData`) and fullscreen overlay. State
      whether they are unreachable for a removed panel or branch the same way, and include them in 4.5.
   d. Because `PanelCardBody` calls its hooks unconditionally (React rules), say the branch is taken in the parent before
      `PanelCardBody`/`PublicPanelBody` mounts, so the executor does not try to early-return inside the body.

3. **D5 proof plan gaps.**
   a. Add the anonymous public-dashboard viewer (public grant row, no session, no share token) to the 4.1 route matrix,
      and a case where the dashboard is public AND B is revoked (proves a public grant never keeps B's Output live; the
      ticket names "public read paths" explicitly). Add the mutation "admit a NULL-grantee/public grant" alongside the three
      listed.
   b. Re-state the non-BYPASSRLS variant's purpose. The standing query runs on the privileged (BYPASSRLS) pool by design,
      so "proving the decision does not depend on RLS bypass" is not what it proves and is not testable as written. What it
      must prove: under prod-shaped roles the decision is right for owner, viewer and anonymous/share callers, and it is
      load-bearing that the query is NOT run in the caller's context. Add the mutation "run the standing query under
      `withUserContext(caller)`" (owner A cannot see B's grant on C's pipeline under V39 RLS; an anonymous caller sees no
      grant rows), which must turn the variant red.

### Non-blocking notes

- D1 sketch references `d.owner_id` without listing the `dashboards d` join; trivial.
- Seam test (D3/4.4): there are two client decoders of the panel list (`panelService.fetchPanels` and
  `publicDashboardService.fetchPublicDashboardPanels`); parse the fixture through both.
- HEL-1575 warm restore (`itemsOrigin: "restored"`) shows a pre-revoke panel copy until the network list lands; client-side
  cache of data the browser already had, not a server leak. Worth one sentence in Risks.
- `PanelCardBody.tsx` (374) and `PanelCard.tsx` (353) are near the 400-line limit; the removed-state component should be
  its own file.
- Viewer copy "The person who added this panel no longer has access" discloses a grant change to viewers; within D4's
  stated choice, flagged only for the final gate's judgment.
