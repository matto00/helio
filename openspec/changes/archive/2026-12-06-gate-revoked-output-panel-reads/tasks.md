## Standing Constraints

- [C1] Owner ruling: read-time gate (option a); no lock/detach on revoke; no migration, no backfill; re-grant restores.
- [C2] Owner ruling: only dashboard ownership or an `editor` dashboard grant keeps a creator's Output live; viewer and public grants never count.
- [C3] Owner ruling: the creator must also be the Output pipeline's owner or hold an `editor` grant on it.
- [C4] Each route's existing caller 404/403 rules stay unchanged; the new check is about the Output's creator only.
- [C5] No owner, grantee or user id in any response; new wire fields get schema + seam test in this PR.
- [C6] Red first: write and COMMIT the failing tests of group 4 (as .txt evidence) before any implementation task.
- [C7] Any "access removed" copy/UI choice beyond design.md D4 is escalated, not invented.
- [C8] The standing query runs on the privileged pool with explicit predicates, never in the caller's DB context (skeptic design-1 CR3b).
- [C9] Share/public removed panel: title only "Unavailable", no body line, neutral glyph (owner copy ruling, 2026-12-06).

### Backend

## 1. Standing check and wiring

- [x] 1.1 Add the standing query (design D1): one explicit-SQL privileged-pool statement returning the live Output ids for a dashboard (`OutputStandingOps.liveOutputIds`, mixed into `OutputRepository`)
- [x] 1.2 Add the shared wrapper (`liveIds`/`isLive`, design D2): `liveOutputIds`/`isLive` live on `OutputRepository` itself, which every gated path already holds, so no extra `ApiRoutesCoreWiring` wiring is needed and none can be forgotten
- [x] 1.3 Gate `PublicPanelOutputResolver.resolvePanelOutput` and `panelIdsByOutput` (non-live -> existing "Output not found" 404)
- [x] 1.4 Gate `PublicPanelRowsResolver.resolveRows` (non-live -> empty page)
- [x] 1.5 Gate `PublicPanelListResolver`: `outputAccess: "removed"`, no `dataAsOf`, no `orphaned` for non-live panels
- [x] 1.6 Gate `DashboardPanelStatusService.status` (omit item and source names)
- [x] 1.7 Add the predicate to `DashboardChangesRepository`'s SQL (omit Output and its time)
- [x] 1.8 Filter `AskAccess.resolve(DashboardScope)` to live Outputs
- [x] 1.9 Add `outputAccess` to the panel response protocol/JSON format only (no domain field); writes ignore it (design D3)

### Frontend

## 2. Contract and client state

- [x] 2.1 Add optional read-time `outputAccess` (enum `removed`) to `schemas/panels/panel.schema.json`; run the schema-drift check
- [x] 2.2 Add `outputAccess?: "removed"` to the client panel type and decoding
- [x] 2.3 New hook-free removed card (own file); `PanelCardHeader` gains a `removed` prop (no Fullscreen/Refresh/inspect; menu Rename+Delete, +Bind for owner; viewer no menu); no `onCardClick`/`handleDetail`; phone: title row; copy per D4
- [x] 2.3a Choose removed vs live card where panels mount: `DesktopPanelGrid`, `MobilePanelStack`, `PublicPanelGrid`, `PublicDashboardViewerPage` stack
- [x] 2.3b Owner rebind from the removed card mounts `OutputPicker mode="swap" swapPanelId` directly; `PanelDetailModal` gets a hook-free guard above `usePanelDetailData`
- [x] 2.4 `replacePanelFromServer` carries `outputAccess` across writes that keep `outputId`; a rebind drops it
- [x] 2.5 `feedingOutputIds` (and any other dashboard-level Output-id fan-out) skips removed panels
- [x] 2.6 Detail modal and fullscreen: no entry action for a removed panel; render the removed state before data hooks if reached (fullscreen is only reachable from the live `PanelCard`, which is never mounted for a removed panel)

### Tests

## 4. Tests (written and committed red BEFORE groups 1-2, per C6)

- [x] 4.1 Backend revoke spec: revoke, downgrade, pipeline-grant revoke, re-grant, public dashboard + revoke; every route in the spec for owner, viewer, share token and anonymous public viewer
- [x] 4.2 Non-BYPASSRLS variant: the spec runs on the `helio_app_test` (NOBYPASSRLS) app pool and `helio_privileged` pool, i.e. prod-shaped roles (`TwoUserRlsApiFixture`)
- [x] 4.3 Mutations: drop dashboard clause, drop pipeline clause, admit viewer, admit public grant, run under `withUserContext`; each turns a test red (evidence/green-and-mutations.txt)
- [x] 4.4 Seam: backend writes `shared-test-fixtures/panel-output-access/removed-panel-list.json`; frontend parses it through both list decoders
- [x] 4.5 Jest: removed state per role, no data request (desktop card, phone stack, public grid and stack, detail modal guard, `feedingOutputIds`), marker survives a write and a rebind drops it, no Fullscreen/detail item, owner rebind opens the picker with no request
- [x] 4.6 Playwright (lane DB): revoke then owner, viewer and share view show the states
- [x] 4.7 Run the full affected spec files and the sbt shards touched; record evidence
