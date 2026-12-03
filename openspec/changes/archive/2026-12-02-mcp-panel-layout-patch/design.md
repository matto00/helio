## Context

- `update_dashboard_layout` (`helio-mcp/src/tools/writeDeletesLayout.ts` + `layoutHandlers.ts`) PATCHes
  `/api/dashboards/:id` with whole breakpoints; a listed breakpoint becomes that breakpoint's complete layout.
  `expectedLayoutVersion` is required (HEL-1524).
- Backend: `DashboardWrites` + `LayoutCasRetry` store a layout as a compare-and-set on `layoutVersion`. With an
  expected version a mismatch is a 409 whose body carries the current dashboard (`layout`, `layoutVersion`); helio-mcp
  turns that into `HelioLayoutConflictError` (`helioApi/dashboards.ts` `withLayoutConflict`) and `layoutConflictResult`.
- Panel creates append the new panel to every breakpoint under a row lock and return `layoutVersion` (HEL-1525,
  `PanelLayoutPlacement`). `auto_layout_dashboard` packs named panels below the rest and keeps every other panel.
- `place_outputs` already sizes via a follow-up auto-layout (`placementsHandlers.ts`); `create_content_panel` does not.

## Goals / Non-Goals

Goals: move/resize named panels without the full list or a fresh version; size a content panel at create; point the
panel-creating tools at the layout tools. Non-goals: see proposal.md.

## Decisions

**D1. Read-modify-write in helio-mcp, no new backend route.** The backend's per-breakpoint write already keeps
unnamed breakpoints, and its CAS refuses a write resolved against a stale read. A tool that reads the live dashboard,
patches only the named items and writes with the read version is therefore never last-writer-wins: any write between
the read and the PATCH makes the PATCH a 409 and nothing is stored. Alternative (a `PATCH .../layout/items` route):
more surface (route, schema, Scala tests) for the same guarantee; rejected, and would have needed an escalation.

**D2. Tool shape `move_panels`.** Inputs: `dashboardId`; `items` [{panelId, x?, y?, w?, h?}] with optional
`breakpoint` (default `lg`), OR `layouts` {lg?,md?,sm?,xs?} of the same item shape (mirrors
`update_dashboard_layout`'s exactly-one-of rule); optional `expectedLayoutVersion`. Each item must change at least one
of x/y/w/h; omitted fields keep the stored value. A panel absent from a named breakpoint's stored layout needs all four
fields (otherwise a clear error, no write). Duplicate panelIds within one breakpoint are an error. Every named
`panelId` MUST be one of the dashboard's live panels (`getDashboard`'s `panels`), checked on every attempt's base;
otherwise an error naming the id and no PATCH. This is required because `PATCH /api/dashboards/:id` silently DROPS
items for panels not on the dashboard and answers 200 (`LayoutPolicy.onlyPanels`, pinned by
`DashboardLayoutGhostWriteSpec`), and a deleted panel's ghost item can still sit in the stored layout. After a
successful write the tool also checks that each named item is in the returned layout with the requested fields and
returns an error naming any mismatch (never a silent no-op). Bounds and overlap are validated by the backend (400
surfaced verbatim, nothing saved); helio-mcp does not duplicate the geometry rules. Moving one panel rewrites the whole
named breakpoint, so a stored-bad breakpoint (an existing overlap elsewhere) 400s naming other panels; the description
says so. Every PATCH carries `expectedLayoutVersion` (the base's version): without it the backend's own 3-attempt retry
would merge a stale whole breakpoint. Name chosen over `update_panel_layout` so it cannot be confused with the whole-breakpoint tool.

**D3. Bounded rebase-retry, guarded.** Without `expectedLayoutVersion`: attempt 1 reads via `getDashboard`; a 409 hands
back the current dashboard; the tool re-applies the SAME named changes to that layout and writes with its version. At
most 3 PATCH attempts (matches backend `LayoutCasRetry.MaxAttempts`), then `layout_conflict`. Before any retry, if any
named panel's stored item in any named breakpoint differs between the base the previous attempt used and the
conflict's current layout (moved, resized, removed or added), the tool stops and returns `layout_conflict`: another
writer changed a panel this call is about to set, so overwriting it would be silent loss. Changes to panels not named
are carried forward untouched (they are in the fresh base). With `expectedLayoutVersion`: if the read's version
differs, return `layout_conflict` without writing; otherwise one PATCH, a 409 surfaced, never retried (HEL-1524 contract
for callers who hold a version). The conflict result is move_panels-specific (not `layoutConflictResult`'s wording,
whose "call again with expectedLayoutVersion ... not retried" would be false after a retry and push agents into strict
mode): `{error: "layout_conflict", reason: "named_panel_changed" | "attempts_exhausted" | "version_mismatch",
changedPanelIds?, attempts, currentLayoutVersion, dashboard, nextStep}` where `nextStep` says to re-plan against
`dashboard.layout` and call `move_panels` again (version optional). Tests assert reason, attempts and nextStep.

**D4. Requirement change.** "MCP layout tools surface a layout conflict without retrying" is narrowed: the never-resend
rule stays for every write resolved against the agent's own read; `move_panels` may retry only by re-resolving its
named changes against the server's current layout. A re-send of a stale layout remains forbidden everywhere.

**D5. `create_content_panel` sizing.** Optional `w`/`h` (12-column units, positive ints; one given → the other defaults
to 4, as `place_outputs`). When present: create, then `auto_layout_dashboard` with that one panel and no precondition
(same reasoning as HEL-1524 D5 for `place_outputs`: the create bumped the version; the server packs against the live
row and never drops a panel it was not given). A pack 409 is surfaced via `PlaceOutputsPackConflictError`-style
result naming the created panel id. Result shape is unchanged: the created panel as the backend returned it
(which already carries `layoutVersion`, HEL-1525; verify on the live response), with `layoutVersion` replaced by the
pack's version when a pack ran, so the returned version is always the latest this call produced.
"Place after panel X" is a non-goal: create then
`move_panels`.

helio-mcp's `PanelResponse` type gains `layoutVersion?: number`.

**D6. Descriptions.** Additions are separate trailing sentences, so HEL-1958's edits to the form paragraph merge
cleanly. The five layout tools' descriptions (place_outputs, create_content_panel, update_dashboard_layout, auto_layout_dashboard, move_panels) stay under 4096 chars (a test in movePanelsSeam.test.ts enforces those five; other tools are out of scope).

**D7. Files.** New `src/tools/movePanels.ts` (registration) and `src/tools/movePanelsHandler.ts` (zod-free logic),
registered next to the layout tools. No file grows past ~400 lines.

## Risks / Trade-offs

- [Same-panel guard is per item, so a concurrent change to a neighbor can make our target overlap] → backend 400,
  nothing saved, surfaced verbatim; the agent re-plans.
- [Read adds one GET per call] → small; removes the agent's own re-read.
- [Ghost items for deleted panels in the stored layout] → the backend strips them from any breakpoint it writes, and
  from unnamed breakpoints too (`DashboardLayoutGhostWriteSpec`); no live panel moves, so the README says "every other
  panel keeps its placement", never "unnamed breakpoints are byte-identical".
- [`getDashboard` finds the dashboard in one `listDashboards(200)` page] → a caller seeing more than 200 dashboards can
  get a false not-found; the same limit already applies to `get_dashboard`; noted in the README, not fixed here.

## Planner Notes

- Self-approved: no new dependency, no backend/API change, no breaking change to existing tools.
- Evidence: helio-mcp jest red-first with mutations; a live seam probe against a lane backend (real Postgres,
  `helio_hel1768`) proving a concurrent move of an unnamed panel survives a `move_panels` retry and a concurrent
  move of a named panel is surfaced.
