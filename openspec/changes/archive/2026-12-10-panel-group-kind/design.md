## Context

HEL-2030 merged a flag-gated, display-only POC (`frontend/src/features/panels/ui/grid/story/`: title grouping, layout,
view-mode content height, one-block edit). Nothing is stored. Slice 1 adds the stored `group` kind on top.
## Decisions

**D1 Storage.** `panels.kind = 'group'`, config in a new `group_config JSONB NULL` column. V157 copies V108's pattern:
drop/re-add `panels_kind_check` adding `'group'`, add the column, inside the same `NO FORCE`/`FORCE ROW LEVEL SECURITY`
bracket. Config `{members:[{panelId, role?}], arrangement}`; `arrangement` defaults to `auto` on create. Backend module
`domain/panels/GroupPanel.scala` follows `FormPanel.scala` (Kind, Config with `decodeCreate`/`Patch.decode`,
`applyPatch`, `validateConfig` for shape: 2..8, distinct ids, role/arrangement enums, no self-reference).

**D2 Cross-panel validation.** Shape checks stay pure (`validateConfig`). Membership checks (every member is a live
panel of the group's dashboard, not a `group`, not in another group) run INSIDE the repository write transaction
(create: next to `PanelLayoutPlacement` in `PanelMutationRepository`; update: `PanelPatchApplier`'s transaction; batch:
`PanelBatchWrites`' transaction), never in the pre-transaction `constructPanel`/`PanelUpdateValidation` (TOCTOU). Lock
sequence, per `panel-row-lock-order`: (1) one id-ordered `SELECT ... FOR UPDATE` over the group row (if it exists) plus
every panel in its old and new member lists (batch: the union over all groups in the batch); (2) the dashboard row
`FOR UPDATE`; (3) re-read the group's config and the membership as fresh statements (READ COMMITTED sees a committed
winner; members to re-append come from this post-lock read, and if it shows members beyond the step-1 set, lock those
too, in id order, and re-read); (4) config and
layout writes. Two concurrent creates listing A both lock A's row, so the second reads A as taken and answers `400`.
A group delete takes the same order (group + member rows by id, then the dashboard row) before re-appending members.
An unknown or foreign member id gets one message ("Member panel not found on this dashboard") so existence never leaks.
A batch create cannot reference panels created in the same batch (ids are server-assigned). More than one hero: written,
and the SINGLE create/update response carries an additive `warnings: [string]` (protocol case class in `PanelProtocol`
plus the response schemas; absent from list reads and from batch responses, where the hero rule is not warned).

**D3 Membership and the grid layout.** Members are not grid items. Group create removes the members' items from every
breakpoint and places the group at the members' bounding box at each breakpoint where all members have items AND the box
intersects no non-member item, else via the existing default placement. Adding a member removes its items; removing
one appends it back (`insertPlaced`). Deleting a group appends its members back (ungroup).
**Dangling members are tolerated, not pruned** (skeptic option b): panels also disappear through
`deleteByOutputIdInternal`, `replaceContents` and the V94 `output_id` FK cascade, which run no panel-service code. So a
stored `group_config` may hold ids of deleted panels: render skips them, the group editor lists and saves only live
members, the in-another-group check ignores them, and a write validates only the submitted list (a dangling id that is
submitted gets the not-found `400`). A group with < 2 live members stays readable and renders what it has.
**Client layout sync.** Group create and any config PATCH that changes membership return an additive
`dashboardLayout: {layout, layoutVersion}` (response schemas, protocol). Before ANY membership write (group create,
membership PATCH, group delete) the client awaits a NEW promise-returning flush: `LayoutFlush = (() =>
Promise<"ok" | "failed">) | null`; `persistLayout` keeps the in-flight PATCH promise (not only the layout), so a flush
while the same layout is in flight awaits that save; nothing pending resolves `"ok"` at once. `"failed"` = a rejected
save, or a 409 rebase that leaves the layout still pending; it aborts the membership write with a message. Exposed as
an async `flushLayout` on `SaveStateContext` (today void, `PanelGrid`-only) so `GroupConfigEditor` and the add-panel
"Group" picker reach it. Then the client adopts the returned layout and version (a lossless re-baseline), or, after a
group delete (stays `204`, `PanelRoutes`), refetches the dashboard through the existing dashboard-load thunk.
A config PATCH that does not carry `members` (e.g. arrangement only) skips membership validation entirely.

**D4 The grid set (layout-repair hazard).** Today `DashboardLayoutRepair.isIncomplete` (server) and `repairableBreakpoints`
+ `resolveDashboardLayout` (client) treat any panel without an item as missing and re-add it, which would pull every
member back onto the grid. One server helper (grid panel ids = `panelIdsInternal` minus members) replaces the live set
in `DashboardLayoutRepair*`, `LayoutPolicy.onlyPanels`/`resolveOnLive` callers and `AutoLayoutService`; a repair that adds
a member is `400`, a layout PATCH treats a member item like an unknown id today. One client selector (`gridPanels`)
feeds `resolveDashboardLayout`, `repairPatch`, `useLayoutSave`, `liveEntries` and tidy. `DashboardLayoutRepairSeamSpec` +
`repairPatch.seam.test.ts` gain a group case.

**D5 Height (measured, `prototype-measurements.md`).** On main's POC at lg/md/sm (rowHeight 52, margin 12, stored h 5 =
308 px): content-fit + `reflowColumns` gave no scrollbar anywhere (scrollHeight == clientHeight), 1004/1004/1002 px (long
markdown), 577/576/575 (short), the panel below one 12 px margin under it. Edit mode clipped the markdown by 650 px at
the stored 308 px and its resize was a no-op. Settling: ~1.7 s, two stages (markdown, image load), ~700 px slide.
- **Stored `h` is a minimum.** View mode draws `max(stored h, content units)` (fractional), so panels below only move
  down (the unmeasured "pull up" path is gone by construction); the view layout is never persisted (no-op `onLayoutChange`).
- **Edit mode draws the same content-fit height, ceiled to whole rows.** A pure forward map `toEditLayout(stored,
  contentRows)` gives each group `h = max(stored h, ceil content)` and shifts items below by whole rows (integer
  `reflowColumns`); RGL runs with `noCompactor` + `preventCollision` as today, so a gesture changes only the dragged or
  resized item. A pure inverse `editToStored(stored, display, gestureItemId)` keeps every untouched item's STORED
  coordinates and converts only the gesture item: its stored `y` is the display `y` minus the shift the forward map
  applies at that position; a group's stored `h` is unchanged on a drag and is the display `h` on a resize (the user's
  minimum; `minH` = content ceiling, so a resize can only set a minimum at or above the content). If the converted
  stored layout would overlap (free in display coordinates but colliding in stored ones, e.g. Y dropped in column B at
  display 6..12 beside a group whose push moved Z, stored 5..8, down to 15..18), the gesture is REJECTED: snap back, no
  stage, exactly like a `preventCollision` refusal. Properties (tested on generated layouts plus that named case): every
  untouched item's stored coordinates are unchanged; the gesture item's forward-mapped display position equals where
  it was dropped; the staged stored layout passes the same overlap/bounds check as the server's `LayoutValidator`.
  (Moving a group re-draws the items it used to push at their own stored positions: intended.) Only gesture stops stage
  a save; RGL's mount or content-change echo never does, so pushed positions are never persisted. Accepted: a minimum
  set by a resize at a narrow width can leave a gap below short content at a wider width; a rejected drop snaps back
  with an inline hint ("This spot overlaps a panel moved down by a group").
- **Auto-groups get the same edit treatment** (content-fit, not the POC's clipped box): drawn via the forward map on
  their members' bounding box, dragged via `expandCompositeItems` after the inverse; resize of an auto-group is disabled
  (the POC's resize was a measured no-op).
- **Hero media reserves a 16:9 slot until its image loads**, to remove the second stage of the jump. Measured choice
  (final-gate ruling): in `media-left` / `media-right` the hero slot is **16:10**, not 16:9, because the two-column row
  is as tall as the text beside it and 16:10 left the least dead space there. 16:10 is the placeholder ratio chosen on
  that measurement; slice 2 must not "fix" it back to 16:9.

**D6 Rendering.** The ticket's roles and kind defaults (spec `panel-group-rendering`) replace the POC's `StoryRole`.
`planStory`/`StoryLayout` gain `auto` (headline strip, hero main, body beside the hero at >= 8 columns at lg-equivalent
width, else under it, body capped ~68ch, detail full width, supporting even row) beside the four presets. One card draws
stored and automatic groups; members keep `StoryMemberBody` (own Output, data, refresh). `PanelContent` routes `group`
(today an unknown kind falls to `MetricRenderer`).

**D6 (final-gate round 1): placement is by ROLE, under every arrangement; config order only breaks ties.** A stored group
is drawn in bands: the headline strip on top, then the main band (the hero beside the body at >= 8 lg-equivalent
columns, else the body under the hero), then the supporting row, then the detail, each below full width. Members keep
their roles' band whatever their config position; inside a role (and inside the supporting row and the headline strip)
config order decides the sequence. `planStory` no longer takes an `order`: it takes `supporting` (the members drawn as
one even row, any kind, between body and detail) and `pairs: false` (a stored group's detail never sits beside a
hero chart). The arrangement presets (`stack`, `media-left`, `media-right`, `overlay`) choose only the hero's geometry
(image beside, over or under the text); they never reorder roles. A `supporting` member is sized by its own kind (a
text member a text block, a chart a chart slot), not a fixed 320 px slot. Automatic (same-title) stories keep the
POC's fixed role order and its two-column body.

**D7 Automatic grouping.** On by default (the AC requires News Overview, which has no stored group, to render as one);
`localStorage["helio.storyPanels"]==="off"` opts out. Default-on applies on every surface HEL-2030 wired: desktop grid,
phone stack, public/share viewer (`PublicDashboardViewerPage`, `PublicPanelGrid`, `PublicStoryCard`), home thumbnails
(`IconThumbnail`, `iconBlocks`) and tidy. On each, `computeStoryGroups` runs only over panels that are neither groups nor
members, so explicit groups win. Default arrangement: an auto-group defaults to `stack` (POC, localStorage-overridable),
so the AC's 6+6 image+markdown pair is image above text; a stored group defaults to `auto`. A stored group's arrangement
menu PATCHes the config (owner/editor only).

**D8 Editing a group.** Detail-modal subtype editor `GroupConfigEditor` (via `renderSubtypeEditor`): member list with
role select, move up/down, remove; "Add member" lists dashboard panels in no group and not groups; arrangement select;
save through the validated PATCH, showing `400` messages and the hero warning. The add-panel menu (`OutputPicker`
`CONTENT_PANEL_KINDS`) gains "Group": a picker of 2..8 eligible panels plus a title. Viewers see no edit controls. A
stored group's menu keeps the POC's per-member editor items (`StoryPanelCard.tsx`) beside "Group settings".

**D9 Slice-2 surfaces in slice 1 (no crash, no lost panel).**
- Dashboard duplicate (`DashboardSnapshotRepository` copies `PanelRow` verbatim; `idMap` from live rows, `:31`) and
  import (decodes config verbatim; `idMap` from the payload, `:134`) remap member ids with `idMap.get` and DROP an
  unmapped id (a dangling member, D3), never carrying a source id across and never `idMap(...)` (500). Import then
  checks shape (roles, arrangement, a repeated id, a member that is a group, at most 8) as a `400`, but accepts a group
  left with < 2 members by dropping (D3 tolerance); its members simply have no grid items, as in the source.
- `POST /api/panels/:id/duplicate` on a group: `400` ("Duplicating a group is not supported yet").
- Export: generic, unchanged. `PatchSetPreviewPanelProjection.withTitleAndAppearance` gains a `GroupPanel` arm (and
  the missing `FormPanel` arm, same MatchError). Dashboard-changes and panel-status are output-only: unchanged.
- Public/share grid and the phone stack: a group renders no chrome; its members are drawn as ordinary panels (phone: in
  member order at the group's stack position; public grid: the group item is dropped and members take default items).
  Stored groups and their members never enter auto-grouping on these surfaces (D7).
- helio-mcp, proposals, assistant: `group` is excluded from agent-facing kind lists (`AGENT_SURFACE_EXCLUSIONS` with a
  reason); verify each helio-mcp read of panels passes an unknown type through without throwing.
## Registration sites (from the tree, `BE`=backend/src/main/scala/com/helio, `FE`=frontend/src)

BE: `domain/model/Panel.scala` Registry + `PanelKind`; `domain/model/model.scala` `PanelType.fromString`/`asString` (keep
it first in file for `check-schema-drift.mjs`); `domain/panels/PanelConfigCodec.scala` (`encodeConfig`, sealed
`CreateConfig`, `decodeCreateConfig`, `applyConfigPatchUnsafe`); `services/panels/PanelServiceHelpers.scala`
(`buildNewPanel`, partial matches); `PanelCreateBuilder`, `PanelUpdateValidation`, `PanelBatchWrites`, `PanelPacker`
bounds; `infrastructure/persistence/panels/PanelRepository.scala` table + config tuple, `PanelRowMapper.scala` (unknown
kind silently becomes `OutputPanel`); `DashboardSnapshotRepository.scala` (duplicate, import match);
`DashboardServiceValidation`, `DashboardSnapshotImport`; `PanelMutationRepository` (duplicate);
`PatchSetPreviewPanelProjection`, `PatchSetApplyRollback`/`PatchSetUndoInverse` optional field names;
`DashboardLayoutRepair*`, `LayoutPolicy`, `AutoLayoutService`; `ProposalPanelSupport`, `DashboardProposalService`,
`AssistantProposalDashboardSchemas` (exclude). Schemas: `panels/panel.schema.json`, `create-panel-request`,
`create-panels-batch-request`, `update-panels-batch-request`, create/update response `warnings`;
`scripts/lib/agentFacingPanelTypes.mjs`. FE: `types/panelConfigs.ts`, `types/panel.ts` (`emptyConfigForKind` exhaustive),
`state/panelNarrowing.ts`, `state/panelPayloads.ts`, `ui/PanelContent.tsx`, `ui/OutputPicker.tsx`,
`ui/detailModal/renderSubtypeEditor.tsx`, `usePanelDetailEditState.ts`, `ui/grid/mobilePanelHeights.ts` (exhaustive),
`home/ui/IconThumbnail.tsx`, `dashboards/ui/PublicPanelBody.tsx`, `MobilePanelStack.tsx`, `DesktopPanelGrid.tsx`,
`PublicPanelGrid.tsx`. helio-mcp: `tools/writeEdits.ts`, `placements*.ts`, `helioApi/panels.ts`, `tools/proposal*.ts`.

## What slice 2 inherits

`create_panel_group` (helio-mcp) with the resolved-layout answer; proposal/propose_dashboard/apply groups; group-aware
public/share rendering (paged list may split a group from its members) and phone `StoryStackCard` for stored groups;
duplicating a single group (deep copy); export schema; dragging panels in and out of groups.

Cycle 2 changes to what is handed over (evaluation-1):

- The layout flush is no longer a function in `SaveStateContext` or a thunk argument: it lives in `layoutFlushRegistry`
  (`setLayoutFlush`, `flushLayoutNow() -> "ok" | "failed"`), so a membership write and a group delete await it and stop on
  `"failed"`. Slice 2's drag-in/drag-out should call the same registry.
- The phone stack and the share viewer still draw a group's members as ordinary panels, but now receive the members' ids
  (`MobilePanelStack` and `PublicPanelGrid`/`useStoryLayout` take `groupedIds`) so a stored group's members never merge into
  an automatic story there. Slice 2 replaces this with a group card.
- A group left with no live member is an ordinary grid card whose body says it is empty (`GroupRenderer`).
- A changed PATCH rule: a group `members` list is always validated, including an unchanged id set (a resubmitted deleted id is
  refused); a one-member group imports (the remap repairs the config) instead of failing the import.
- A markdown member's slot is capped at 512px, so a long markdown member scrolls inside its slot (accepted at the final
  gate: the ticket lets a member scroll inside its own slot, the group itself never scrolls). A stored group's text
  slot is keyboard-focusable (`tabIndex 0`, named) so it can be scrolled from the keyboard.
- MCP read (task 9.7): helio-mcp read tools pass the dashboard export's panels through with no closed panel-kind list, so
  a group dashboard reads without change, but no MCP read of a group dashboard is exercised yet. Slice 2 (which adds
  `create_panel_group`) must exercise one.
## Risks

Turning auto-grouping on can merge same-title panels in existing e2e specs on every D7 surface (desktop, phone,
public/share, home): grep e2e for adjacent same-title creates and re-run them. Scope is large for three cycles: cycle 1
should land the backend (D1-D4, D9 server parts) plus the seam test before the frontend. Fix-in-PR: a file grown past
~400 lines is split in this PR (`PanelRepository.scala`, `DesktopPanelGrid.tsx`, `StoryPanelCard.tsx` are close).
## Planner Notes

Self-approved: D5 (measured), D7 (AC wording), D9 degrade, one not-found message, additive `warnings`/`dashboardLayout`.

Executor simplifications, deliberate (each pinned by `PanelGroupBatchSpec`):

- `POST /api/panels/batch` refuses a `group` item (`A group cannot be created in a batch; create it with POST /api/panels`):
  membership checks and the layout rewrite live in the single-create transaction only.
- `POST /api/panels/updateBatch` refuses an item that names `members` for a group (`GroupPanel.BatchMembersMessage`);
  an arrangement-only batch item is allowed. Before this check the refusal surfaced as the generic "Batch update failed".
- Import and duplicate-dashboard drop a foreign or unknown member id rather than refusing the whole import
  (`GroupConfigRemap`).
- Patch-set preview projects only title and appearance of a group (`PatchSetPreviewPanelProjection`) and feeds no layout
  membership; undo restores the prior stored layout through `dashboardService.update`, whose layout validation already
  uses `gridPanelIdsInternal` (`DashboardWrites`). So `gridPanelIdsInternal` is not wired into preview/undo separately.
  Revisit in slice 2 if a patch-set op can create or regroup panels.
- `appendBack` keeps the one default size for every kind (a per-kind size is not needed by any slice-1 surface).
- Agent surfaces (proposal wire, helio-mcp write enums) exclude `group` (`AGENT_SURFACE_EXCLUSIONS`); helio-mcp read
  tools pass panel JSON through with no closed kind list, so a group in a listing is returned as stored.

## Delivery addendum: CI deadline

PR #1418's CI shards `backend (1)` and `backend (0)` were stopped by `scripts/ci-sbt.sh`'s 720 s in-step deadline with every
test green. This PR's edits to core models invalidate the cached sbt compile, so each PR leg compiles for about a minute
before its tests start. Owner ruling (escalation `raise-ci-deadline-in-pr`): raise the deadline in this PR, measured.

Measurements (run 48572123238 attempts 1-3 for the PR; `gh api .../jobs` step durations for main):

- `backend (1)`, ci-sbt start to kill: main-compile of the PR 28 + 184 Scala sources = 58-59 s (main's own legs: 18 s), test
  compile starts at +81-82 s, tests run ~639 s; the test summary (2686 ok, 9 canceled) printed at +720.5 s, i.e. the deadline
  fired as the last specs finished. A second attempt was killed at +720 s before its summary. Step durations 724 and 728 s.
- `backend (0)`: stopped at 725 s on attempt 1, then 605 s on attempt 2 with the same code (+120 s of runner variance).
- `backend (2)` 653 s and `backend (3)` 465 s completed.
- Main's last 12 runs (48 `backend (n)` legs, step "Compile and test"): 316-622 s, median 476 s, mean 476 s (main run
  48531359403 `backend (1)`: 548 s, 18 s compile + 506 s tests). The coordinator's "400-640 s" is right at the top end; the
  low end is 316 s.

Chosen numbers (all in `.github/workflows/ci.yml`, "backend" job, comments rewritten with them):

| Bound | Was | Now | Why |
| -- | -- | -- | -- |
| `ci-sbt.sh --deadline` | 720 s | 840 s | 119 s over the slowest completed PR leg (721 s), 218 s over main's worst (622 s); no fifth shard needed |
| "Compile and test" `timeout-minutes` | 13 (780 s) | 15 (900 s) | deadline 840 + ~33 (25 capture + 5 grace + 3) = ~873 s < 900 s |
| backend job `timeout-minutes` | 16 (960 s) | 18 (1080 s) | 106 pre + 900 + 31 post = 1037 s, 43 s to spare (the margin 960 s left over 917 s); under 3x the 476 s median leg |

`scripts/ci-sbt.sh` has no default deadline and its selftests use their own 6/30 s values, so nothing there is pinned to
720. No other doc cites 720 s.
