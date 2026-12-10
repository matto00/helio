## Standing Constraints

- [C1] Red run committed (as .txt) before any implementation code; mutations recorded for every new guard (C12).
- [C2] /home/matt/Development/helio/.concertino/scratch/HEL-2028/lane-constraints.md is binding in full on every agent.

## 0. Red first (driver constraint C12: committed before any implementation code)

- [x] 0.1 Write the backend validation spec (every 400 case, the two-hero warning, concurrent claim) and run it red
- [x] 0.2 Write the group layout/role jest tests (role defaults, news-overview stack, grid set excludes members, repair,
  `toEditLayout`/`editToStored` properties incl. the named stored-collision rejection case) red
- [x] 0.3 Save both red runs as .txt under the change dir and commit them before any implementation file

### Backend

## 1. Storage and kind

- [x] 1.1 V157 migration: `panels_kind_check` adds `group`, `group_config JSONB NULL`, V108's RLS bracket (re-check origin/main version first)
- [x] 1.2 `GroupPanel.scala` (config, decode, patch, shape validation) and Registry/`PanelKind`/`PanelType` entries
- [x] 1.3 `PanelConfigCodec`, `PanelRowMapper`, `PanelRepository` config tuple and table column for `group_config`
- [x] 1.4 `PanelServiceHelpers.buildNewPanel`, `PanelPacker` bounds, every other registration site in design.md

## 2. Validation and membership

- [x] 2.1 Membership checks inside the repository transactions (create, update, batch) with D2's exact lock sequence
- [x] 2.2 Additive `warnings` (hero) and `dashboardLayout {layout, layoutVersion}` on create/update: protocol + schemas
- [x] 2.3 Group create removes members' items; bounding-box placement only when it covers no other item (D3)
- [x] 2.4 Member add/remove updates the layout; group delete returns members; dangling member ids tolerated (D3)
- [x] 2.5 Grid-panel-id helper used by layout repair, `LayoutPolicy` callers and `AutoLayoutService` (D4)

## 3. Slice-2 safety (D9)

- [x] 3.1 Duplicate/import remap member ids (`idMap.get`, drop unmapped); import 400s incl. a panel in two groups (D9)
- [x] 3.2 Panel duplicate of a group answers 400; `PatchSetPreviewPanelProjection` arms for `GroupPanel` and `FormPanel`
- [x] 3.3 Proposal/assistant/helio-mcp exclusions with reasons; verify helio-mcp panel reads tolerate `group`
- [x] 3.4 Schemas: `group` branch + `GroupConfig` in panel, create, batch schemas; `check:schemas` + agent exclusion

### Frontend

## 5. Types and plumbing

- [x] 5.1 `PanelKind`, `GroupPanel` type, `emptyConfigForKind`, narrowing, payloads, `mobilePanelHeights`, icon
- [x] 5.2 `gridPanels` selector feeding `resolveDashboardLayout`, `repairPatch`, `useLayoutSave`, `liveEntries`, tidy
- [x] 5.3 Promise `LayoutFlush` + async `flushLayout` on `SaveStateContext` awaited before every membership write (D3)

## 6. Rendering (D5, D6, D7)

- [x] 6.1 Ticket roles and defaults reach the card (`storedGroupStoryRoles`: stored role, else `defaultGroupRoles`, mapped to
  the `StoryRole` rendering vocabulary, which is kept, not replaced); `auto` (`autoStoryArrangement`: text beside the image
  from 8 lg-equivalent columns, else a stack) plus the four presets in `planStory`/`StoryLayout`
- [x] 6.2 One group card for stored and automatic groups; `PanelContent` routes `group`
- [x] 6.3 View mode: height `max(stored h, content)`, push-down reflow only, nothing persisted
- [x] 6.4 Edit mode: pure `toEditLayout`/`editToStored` (D5), gesture-stop-only staging; every group (stored AND automatic)
  content-fit through the same forward map (`useStoryLayout`), automatic groups movable but `isResizable: false`; a card
  reports its content height in edit mode too, and its content is no longer a height-constrained flex child
- [x] 6.5 Hero media reserves its slot before the image loads: the stack's image has `aspect-ratio: 16 / 9` in CSS. Deviation:
  the media-left/right presets reserve 16 / 10 (the existing POC ratio), not 16 / 9
- [x] 6.6 Auto-grouping on by default (`off` opt-out) on desktop, phone, public/share, home thumbnails and tidy, only over
  panels in no group and not groups; auto-group default arrangement `stack`, stored-group default `auto`

## 7. Editing (D8)

- [x] 7.1 `GroupConfigEditor`: add, remove, reorder, roles, arrangement; shows 400 and warnings
- [x] 7.2 Add-panel menu "Group" with a 2..8 eligible-panel picker and title
- [x] 7.3 Stored-group arrangement menu PATCHes config; no edit controls for viewers (`StoryPanelCard.stored.test.tsx`: a
  viewer gets no menu, an owner's choice PATCHes, a refused write shows its message and keeps the arrangement)

## 8. Slice-2 degrade (D9)

- [x] 8.1 Phone stack and public/share grid draw members as ordinary panels; nothing lost

### Tests

## 9. Proof

- [x] 9.1 Backend: validation spec green, lock/concurrency case, bounding-box overlap case, duplicate/import remap, group
  delete returns members, Output-delete cascade leaves a readable group which then duplicates and export-imports, repair 400
- [x] 9.2 Seam: backend spec writes `shared-test-fixtures/panel-group/*.json` from the real route; frontend test reads it
- [x] 9.3 Jest green incl. 0.2's red tests and an in-flight-save-then-membership-write case; mutations recorded in `mutation-run-*.txt` (backend M1 caught, M2 SURVIVED and
  is reported as an unpinned guard; frontend: phone/viewer exclusion, role and arrangement mappings, edit-mode height
  reporting, each caught)
- [x] 9.4 e2e: news overview pair is one group (one title/footer, image above text) and no group scrollbar at lg/md/sm
  with the panel below one gap under it; edit mode no clip; drag a panel unsaved, add a group member, save: drag kept,
  no 409/changed-elsewhere toast; a member's own settings open from the stored group's menu
- [x] 9.5 e2e specs that create adjacent same-title panels (desktop, phone, public/share, home) re-run after default-on
- [x] 9.6 Running app in both themes on the flat canvas: screenshots in evidence; settle time re-measured after 6.5
- [ ] 9.7 Slice-2 paths on a dashboard with a group: export, import, duplicate (`PanelGroupSurvivalSpec`), public/share-token
  (viewer jest and e2e), phone (e2e degrade). NOT done: an MCP read of a group dashboard (helio-mcp is untouched by this
  slice and was not exercised); left open for the final gate to rule on
- [x] 9.8 No file created or grown past ~400 lines (`MobilePanelStack.tsx` back to 378 by moving its stack-entry hook to
  `useMobileStackEntries.ts`; the e2e spec split in two); lint, typecheck, format, build, jest (1139 suites), every sbt
  shard including a full services re-run (3701 tests)
