## Context

See proposal.md (Why). Ground truth on the base commit (dd7ea5b03):

- The Home shelf reads `GET /api/dashboards/:id/panels` through `panelService.fetchPanels` (`useShelfContent.ts`), then
  `GET /api/outputs/:id` (and history for metric/chart) for at most 6 Output panels per dashboard. `IconThumbnail.tsx`
  maps every `output` block to `ChartColumn` ("the panel list does not say which kind of Output").
- The route is `PublicDashboardRoutes` (optional-auth, `authorizeResourceWithSharing`); its body is
  `PublicPanelListResolver.panelList`. That method already runs ONE batched statement for the page's bound Output ids,
  `OutputStandingOps.liveOutputIds` (`SELECT o.id FROM outputs o JOIN pipelines ... WHERE o.id = ANY($ids) AND
  <standing predicate>`, system context), to mark non-live Output panels `outputAccess: "removed"`.
- Public and share-token viewers can already read an Output panel's `kind` under the same dashboard gate, through
  `GET /api/dashboards/:id/panels/:panelId/output-meta` (`PublicPanelOutputMetaResolver.resolveOutputMeta`).
- `outputs.kind` is a text column decoded with `OutputKind.fromString`.

## Goals / Non-Goals

**Goals:** `outputKind` on each live Output panel of the panel list at zero added requests and zero added SQL
statements; one distinct glyph per kind in the Home icon preview.

**Non-Goals:** fixing the panel list's existing per-panel `findByIdInternal` reads (`resolveDataAsOf`,
`resolveOrphanedControlIds`); changing `useShelfContent`'s Output reads; icons for `group` or other panel types.

## Decisions

**D1. A top-level read-time `outputKind` on `PanelResponse`, sibling of `outputAccess`.** Set only by the panel-list
resolver; every other `PanelResponse.fromDomain` caller passes nothing, so it is omitted (spray omits `None`).
Alternatives: inside `config` (rejected: `config` is the persisted placement config, writes would have to strip it,
and helio-mcp copies `config` verbatim into exports); a separate `outputKinds` map on the envelope (rejected: clients
would have to join it, and the field belongs to the panel). Never persisted; the write formats ignore it like
`outputAccess` (`panel.schema.json` documents both as read-only).

**D2. The kind comes from the statement the list already runs.** Add `liveOutputKinds(dashboardId, ids):
Future[Map[String, String]]` (Output id -> the raw stored `kind` text) to `OutputStandingOps`: the same SQL as
`liveOutputIds` selecting `o.id, o.kind`. `panelList` uses it in place of `liveOutputIds`. Liveness comes from the
returned row set alone (live = the map's keys), independent of decoding, so the HEL-1863 `removed` semantics cannot
change. The resolver decodes each kind with `OutputKind.fromString`; a kind it cannot decode (e.g. a rolling deploy in
which a migration widened the CHECK before this instance's code knows the new kind, as V141 did for `insight`) leaves
that live panel without `outputKind`, logs one WARN, and never fails the page or marks the panel removed.
`liveOutputIds` is left untouched, so its other callers (`DashboardPanelStatusService`, `AskAccess`,
`PublicPanelOutputResolver`, `isLive`) cannot change. Net statements: unchanged (one batched statement replaced by the
same statement with one more column). Alternatives: read the kind from the per-panel `findByIdInternal` in
`resolveDataAsOf` (rejected: gated on `pipelineRepoOpt`, and ties a display field to an N+1 we may later remove); a
second batched query (rejected: +1 statement per request); `Map[String, OutputKind]` (rejected: an undecodable kind
would either drop a live panel to `removed` or throw).

**D3. Exposed to every admitted caller, including public and share-token viewers.** It is a display hint, and the same
audiences already receive `kind` for the same panel from `output-meta` under the same gate, so no new disclosure. The
access rule (`authorizeResourceWithSharing`) is untouched. Proof: a spec reading the list as owner, viewer grantee,
share token and public viewer asserts each live Output panel's key set equals a LITERAL expected set written in the
spec per audience (never derived from the same response): the owner (and the panel's creator) get `ownerId` and
`meta.createdBy`; anonymous, share-token and non-owner grantees do not; every audience's set is its base set plus
`outputKind`, with no Output name, pipeline id or owner id added. A stranger still gets `404`.

**D4. Contract.** `schemas/panels/panel.schema.json` gains `outputKind` (the 7-value enum, a description saying
read-time, panel-list only, omitted on removed). Register the new enum site in `OutputKindDriftSpec`. Update
`shared-test-fixtures/dashboards/viewer-panels-response.json` (the `output` item gains `"outputKind": "table"`);
`SharedDashboardPanelsSeamSpec` compares the real response's shape to it, so it goes red before the server change.

**D5. Frontend glyphs.** `Panel` (output variant) gains `outputKind?: OutputKind`. A new module
`frontend/src/features/home/utils/outputKindGlyphs.ts` exports an exhaustive `Record<OutputKind, LucideIcon>` (the
compiler forces an entry for a future kind): table `Table`, metric `Hash`, chart `ChartColumn`, collection
`LayoutGrid`, timeline `ChartGantt`, markdown `ScrollText`, insight `Sparkles` (all exported by lucide-react; re-confirm after `npm ci`, which installs the lock's 1.86.0;
none is a panel-type glyph except `ChartColumn`, which already meant "Output"). `buildIconBlocks` carries
`outputKind` on the block (a story takes its lead member's, as it takes its type). `IconThumbnail` draws the kind's
glyph on an `output` block with a known kind, else today's `TYPE_ICONS` entry; each drawn glyph carries
`data-glyph="<kind or type>"` for tests. Same `home-thumb__icon` class and `ICON_SIZE.md`, so colour and size stay
on the existing DESIGN.md tokens; no CSS change is planned (if legibility in either theme proves insufficient, fix it
with existing tokens in `HomePage.glance.css` and record the before/after). The preview uses only the panel list's
`outputKind`, never the Output meta cache, so the glyph is right at first paint and does not change when meta lands.

**D6. Request budget.** No client code adds a request; `e2e/hel1578-home-changed-dot.spec.ts` is run unchanged and
must pass with a zero-line diff to that file.

## Risks / Trade-offs

- [Other lanes: HEL-2035 (Home side lists) and HEL-2029 (backgrounds/appearance)] → the frontend change is confined
  to `IconThumbnail.tsx`, `iconBlocks.ts`, the new glyph module and the `Panel` type. The HEL-2029 branch also edits
  `PublicPanelListResolver.scala` (the `storedLayoutFor` hunk, `dashboardBackground`) and the envelope of
  `shared-test-fixtures/dashboards/viewer-panels-response.json`: different hunks, small conflict expected. Merge from
  main before the final gate, then re-run the statement-count guard and the seam spec.
- [`panel.schema.json` is 404 lines] → it is a JSON contract document, not a source file under CONTRIBUTING's
  line budget; growth is the one property (~5 lines). If a reviewer holds otherwise, move `outputKind`'s definition to
  a new `schemas/panels/panel-output-kind.schema.json` and `$ref` it (one added line).
- [Glyph legibility at ~16px] → evaluated in the running app in light and dark at 1280 and 390 px (screenshots).

## Migration Plan

None: additive read-time field, no migration. Rollback is a revert.

## Planner Notes

- Self-approved: field name `outputKind`; exposure to public/share viewers (D3); glyph choices (D5).
- Statement-count proof is a GUARD, not a red test (it is green on base by construction), labelled so in its doc
  comment. It seeds a dashboard with 12 live Output panels (mixed kinds, some with controls), counts the SQL
  statements the panel-list read executes on BOTH the app pool and the privileged pool (the standing statement runs
  under `withSystemContext` on the privileged pool), follows `OutputHistoryQueryCountSpec`'s mechanism, asserts the
  standing statement (identified by its SQL text/label) appears EXACTLY once, and pins the total with `==` to the count
  measured on the base commit (base and head counts recorded in the spec comment and evidence). Its failability is
  proven by a mutation that adds one statement (a second batched `SELECT o.kind ...`, or a per-panel kind read): the
  guard must go red.
- Red first (red on base): the kind/audience spec, the seam fixture change, the `OutputKindDriftSpec` entry (anchored to
  the new `outputKind.enum` path so it fails while the path is absent), the jest iconBlocks/IconThumbnail tests and the
  new e2e. Committed red before implementation. Guards (green on base, mutation-proven): the statement-count spec and
  `hel1578-home-changed-dot` run unchanged.
- Jest pins that a `removed` Output panel (no `outputKind`) falls back to the chart glyph.
