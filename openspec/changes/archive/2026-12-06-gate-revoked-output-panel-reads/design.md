## Context

See proposal.md, the spec, and `.concertino/runs/HEL-1863/evidence/premise-validation.md`.

Every panel read path resolves `panel -> outputs row` on the privileged (BYPASSRLS) pool after a *caller* gate:
- `api/routes/dashboards/PublicPanelOutputResolver.resolvePanelOutput` (`findByIdInternal`), feeding output-meta and
  provenance (`PublicPanelOutputMetaResolver`), history (`PublicPanelHistoryResolver`), insight
  (`PublicPanelInsightResolver`, plus `panelIdsByOutput`), filter-capabilities and distinct-values;
- `PublicPanelRowsResolver.resolveRows` (own `findByIdInternal`, degrades to an empty page);
- `PublicPanelListResolver.resolveDataAsOf` / `resolveOrphanedControlIds` (`findByIdInternal`);
- `services/dashboards/DashboardPanelStatusService.status` (`findByIdsInternal`);
- `infrastructure/persistence/dashboards/DashboardChangesRepository` (SQL join `panels -> outputs -> history`);
- `services/ask/AskAccess.resolve` for `DashboardScope` (panels -> Output ids; `loadOutput` = `findByIdInternal`).
The owner's and grantees' app reads a creator's panel through these same routes (they cannot read a grantee's Output
via `/api/outputs/:id/*`). `outputs.owner_id` is the Output's creator (`OutputService.create` sets `user.id`), who may
be a pipeline editor. Grants live in `resource_permissions(resource_type, resource_id, grantee_id, role)` with a
unique index on the first three; `role` is `viewer|editor`, `grantee_id NULL` is the public grant.

Owner ruling 2026-12-06 (escalation `HEL-1863-1796589911895-79079a`): read-time gate; editor-only; include the
pipeline check; caller rules unchanged; no migration.

## Goals / Non-Goals

**Goals:** one predicate, one batched query per request, applied on every path listed; a seam-tested
`outputAccess: "removed"` marker; a client state that issues no data requests for a removed panel.

**Non-Goals:** caller ACL changes; form panels (their read already runs in the form owner's context);
`POST /api/outputs/:id/ask` (Output scope, the caller reads through their own pipeline grant, no dashboard involved).

## Decisions

**D1. A single standing query, explicit SQL, privileged pool.** New repository method (e.g.
`OutputStandingRepository.liveOutputIds(dashboardId, outputIds): Future[Set[String]]`) running one statement:
outputs `o` join pipelines `p` (on `p.id = o.pipeline_id`), cross the one `dashboards d` row (`d.id = dashboardId`),
`o.id = ANY(ids)`, and
`(o.owner_id = d.owner_id OR EXISTS editor grant ('dashboard', d.id, o.owner_id))`
`AND (o.owner_id = p.owner_id OR EXISTS editor grant ('pipeline', p.id, o.owner_id))`.
Why privileged + explicit predicates: anonymous share viewers have no `app.current_user_id`, and RLS never runs in
dev/CI (MISTAKES.md), so the decision must not rest on RLS. `role = 'editor'` and `grantee_id = o.owner_id` exclude
the public (NULL) grant by construction. Alternative rejected: reusing `AccessChecker.requireAccess` per Output —
it answers for the *caller*, admits viewers, and would be N queries per dashboard.

**D2. A small service wrapper used by every path.** `PanelOutputStanding` (services/dashboards or
api/routes/dashboards, executor's call) exposes `liveIds(dashboardId, ids)` and `isLive(dashboardId, id)`. Each
path filters with it immediately after it resolves the panel's Output id and before it reads anything from the Output:
- `PublicPanelOutputResolver.resolvePanelOutput`: not live -> `ServiceError.NotFound("Output not found")` (the exact
  error an unresolvable Output gets today), so output-meta, provenance, history, insight, filter-capabilities and
  distinct-values inherit it with no per-route code. `panelIdsByOutput` filters to live Outputs too.
- `PublicPanelRowsResolver.resolveRows`: not live -> `emptyPage(page)`.
- `PublicPanelListResolver`: one `liveIds` call for the page's Output panels; a non-live panel gets
  `outputAccess = Some("removed")`, `dataAsOf = None` and no `orphaned` computation.
- `DashboardPanelStatusService.status`: drop non-live `(panelId, outputId)` pairs before `resolve` and sources.
- `DashboardChangesRepository`: add the same predicate to its SQL (per dashboard in `ids`), so it stays one query.
- `AskAccess.resolve(DashboardScope)`: filter `ScopeSnapshot` to live Outputs; every tool call already re-resolves
  scope, so a revoke mid-ask takes effect on the next call.
Alternative rejected: a check only in `PublicPanelOutputResolver` — rows, list, status, changes and ask bypass it.

**D3. Wire shape.** Optional `outputAccess` (enum `["removed"]`) on the panel object in
`schemas/panels/panel.schema.json`, documented as read-time only and present only on the panel-list read path,
exactly like `controls[].orphaned`. Omitted when live (no change to existing payloads). Writes IGNORE it (skeptic
design-1 CR1, verified: `CreatePanelRequest` is `jsonFormat5` and the update/batch readers in `PanelProtocol.scala` read
only named keys): there is no domain field for it, so it can never be persisted. We do NOT close the request formats
(a client echoing a panel object into a PATCH would break). A test pins that a create, PATCH and batch update carrying
`outputAccess` store nothing and the next list still reflects live standing. Seam: a backend spec writes the real
panel-list response for a removed panel to `shared-test-fixtures/panel-output-access/removed-panel-list.json`, and
frontend tests parse that exact file through BOTH client decoders of the panel list (`panelService.fetchPanels` and
`publicDashboardService.fetchPublicDashboardPanels`) and assert the removed state renders.
No owner, grantee or user id is added anywhere.

**D4. Client.** The panel type gains `outputAccess?: "removed"`. No request for a removed panel's Output may be
issued from any entry point (skeptic design-1 CR2):
- Branch ABOVE every component that owns a data hook (skeptic design-2 CR1). `PanelCard` itself calls `usePanelData`,
  `useOutputRetention`, `useDataInvalid`, `usePanelStatus` and `usePanelCardInspect`/`useOutputMeta` unconditionally, so
  neither it nor `PanelCardBody` can host the branch (an early return after the hooks still fetches; one before them
  breaks the rules of hooks). The choice is made where panels are mounted: `DesktopPanelGrid` (instead of `<PanelCard>`),
  `MobilePanelStack` (instead of `MobileStackPanelBody`), and the public viewer at `PublicPanelGrid` and
  `PublicDashboardViewerPage.tsx` (its stack list), preferably through one hook-free chooser component they all use.
  `PublicPanelTitleRow` is checked and, if it reads anything for the panel, is not mounted for a removed panel.
- The removed card is a new hook-free component in its own file (`PanelCardBody.tsx` 374 and `PanelCard.tsx` 353
  lines are near the limit). Desktop: it keeps the grid drag handle (`onMouseDown` passthrough) and title, reusing
  `PanelCardHeader` with a NEW optional `removed` prop (skeptic design-3 CR2) that suppresses Fullscreen (today gated on
  `isFullscreenEligible`, not a prop), Refresh and inspect, and limits the menu to Rename and Delete, plus "Bind to
  another Output" for the dashboard owner only. Duplicate and Customize are NOT offered (a duplicate would bind another
  panel to a non-live Output; Customize opens the detail modal). A viewer gets no menu. The removed card wires no
  `onCardClick`/`handleDetail`. Phone stack: title row only plus the same actions.
- Rebind (skeptic design-3 CR1): `PanelDetailModal` never mounts for a removed panel. A hook-free guard at the modal's
  entry (above `usePanelDetailData`; covers `MobilePanelStack`'s mount too) renders the removed state if it is reached
  anyway. The owner's "Bind to another Output" action mounts `OutputPicker mode="swap" swapPanelId={panel.id}` directly,
  which reads the caller's own Outputs, not the bound one; the `swapPanelOutput` fulfilment drops the marker (next
  bullet). WHO rebinds matches today: only the dashboard owner can swap (`canUseOutputRoutes`, HEL-1773), so the owner
  gets "Delete the panel or bind it to another Output." and an editor gets "Delete the panel." (owner ruling: "owner sees
  ... delete or rebind"; editors are not given a capability they lack today). If any of this needs mounting a hook on
  the removed Output, the executor escalates under C7 rather than dropping an affordance.
- The marker survives writes: `replacePanelFromServer` (`panelsSliceState.ts`) carries a stored panel's read-time
  `outputAccess` onto the write response when that response lacks it and the panel's `outputId` is unchanged (title,
  appearance, controls, layout, the 30 s `updatePanelsBatch` auto-save); a write that changes `outputId` (rebind) drops it,
  and the next list read is authoritative.
- Dashboard-level fetchers: `feedingOutputIds` (`dashboardMeta.ts`, used by `useDashboardMeta` via `DashboardMetaRow`
  and `DashboardRefreshLine`) skips removed panels; any other dashboard-level fan-out over panel Output ids found while
  implementing (e.g. `pipelineRunFanout.ts`, the panel-status store) is checked the same way.
- Fullscreen overlay: not offered; if reached (stale state) it renders the removed state before any data hook.
Copy:
- owner: title "Access removed", body "The person who added this panel no longer has access to its data. Delete the
  panel or bind it to another Output." Menu: Rename, Delete, Bind to another Output.
- editor (`dashboardAccessContext` can-edit, not owner): same title and first sentence, then "Delete the panel." Menu:
  Rename, Delete.
- viewer: same title and first sentence, no action sentence.
- public/share viewer (`usePublicPanelData` path): "This panel is unavailable." Nothing about access or people.
Use DESIGN.md's shared `StatusMessage` or `EmptyState` component, no new tokens. If the copy or
affordance needs a further product choice, the executor escalates rather than invents.

**D5. Proof.** Red first (C12). Backend: a spec that seeds owner A, editor B, viewer V, a share token, and a public
grant variant; B creates pipeline + Output and a panel on A's dashboard; then (i) revoke, (ii) downgrade to viewer,
(iii) pipeline-grant revoke on C's pipeline, (iv) re-grant, (v) dashboard public AND B revoked (a public grant never
keeps B's Output live); asserting every route in the spec's list for owner A, viewer V, the share-token holder and
an anonymous public viewer (public grant, no session, no token).
Non-BYPASSRLS variant (precedent `DashboardGrantFixture` / `services/panels/DashboardWriteGuardRoutesSpec.scala`): the
standing query runs on the privileged pool BY DESIGN, so this variant proves that under prod-shaped roles the decision
is right for owner, viewer and anonymous/share callers, and that NOT running it in the caller's context is
load-bearing (under V39 RLS owner A cannot see B's grant on C's pipeline; an anonymous caller sees no grant rows).
Mutations, each must turn a test red (recorded in evidence): drop the dashboard clause; drop the pipeline clause;
admit `viewer`; admit a NULL-grantee (public) grant; run the standing query under `withUserContext(caller)`.
Frontend: jest for the three states, "no data request" (card, `useDashboardMeta`, detail/fullscreen), and
"removed panel -> title PATCH fulfilled -> still removed, no data request"; one Playwright spec (2 workers max)
covering owner + share view after revoke.

## Risks / Trade-offs

- [An owner's own panel goes "removed" when the owner lost a grant on someone else's pipeline] -> intended by ruling
  3; the copy says "the person who added this panel" which may be the viewer themself. Accepted.
- [Extra query per request on hot polling paths (panel-status every 15 s)] -> one indexed statement over at most
  `Page.MaxLimit` ids; grants are unique-indexed. Measure in the spec, no N+1.
- [A path missed] -> the spec enumerates every path; the evaluator greps for `findByIdInternal`/`findByIdsInternal`
  under `api/routes/dashboards`, `services/dashboards` and `services/ask` and checks each is gated.
- [HEL-1575 warm restore shows a pre-revoke panel copy until the network list lands] -> client-side cache of data the
  browser already held, not a server leak; the list read replaces it. Accepted.
- [The owner's client reads panels in `output` scope (`panelReadScope.ts`, `/api/outputs/*`), not the gated panel
  routes] -> those routes keep their own caller rules (C4): the owner cannot read another user's Output there unless the
  owner holds that pipeline's grant, in which case the owner is entitled to it anyway. On the owner's client the list
  marker is what stops the reads; this is not a missed server path.
- [Viewer copy reveals that a grant changed] -> within the owner's ruling ("viewer the same"); flagged for the final
  gate's judgment, no further product call made here.

## Migration Plan

None (no migration, no backfill); rollback is a revert. A migration needing to appear is a stop-and-report.

## Planner Notes

- Self-approved: the check is its own small repository/service, not `AccessChecker` (subject is the creator, not the
  caller); rows answer an empty page, other panel routes the existing unresolvable-Output 404 (no new status codes).
- Fix-in-PR: any file this PR creates or grows past ~400 lines is split in this PR.
