## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 89dc47139079a4386b635c859ada990ceb1ae1b5 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **(a) CAS really refuses a stale write.** `LayoutCasRetry.run` (LayoutCasRetry.scala:30-38) refuses at once when
  `expected != existing.layoutVersion`, and on a CAS miss with `expected` set returns `LayoutConflict(current)` without
  a server retry. `DashboardFieldWriteOps.writeFields` runs the layout UPDATE as `WHERE layout_version = expected`
  first in the transaction (lines 50-58). V127's BEFORE UPDATE trigger bumps `layout_version` on EVERY layout change
  by any writer (create append, V122 delete-strip, auto-layout, repair, patch-set). So a helio-mcp write that always
  carries the read version cannot land over a layout change made after the read. D1 holds **provided helio-mcp always
  sends `expectedLayoutVersion` on every move_panels PATCH** (D1/D3 say so; without it the backend's own 3-attempt
  retry would merge the stale whole breakpoint, the HEL-1524 hazard).
- **409 body.** `ServiceResponse.scala:86-87` completes `LayoutConflictResponse(message, DashboardResponse)`;
  `withLayoutConflict` (helioApi/dashboards.ts) maps it to `HelioLayoutConflictError.current`, which carries `layout`
  and `layoutVersion` (dashboard.schema.json requires both). Rebase against that body is sound.
- **resolveOnLive with a partial patch.** `LayoutPolicy.merge`: a supplied breakpoint REPLACES that breakpoint
  entirely (unless multiset-identical); absent breakpoints keep stored. So move_panels must send each named breakpoint
  as the full read base plus its edits, which D2/D3 plan. Before merging, BOTH stored and patch are filtered to live
  panel ids (`onlyPanels`) — see Change Request 1.
- **(b) Narrowing HEL-1524's "never retry".** HEL-1524's own ticket AC (archive/2026-10-13-mcp-layout-version-precondition/ticket.md)
  allows "surfaces the conflict ... or re-reads and reapplies. It must never retry blindly without the precondition."
  Never-retry was a design choice (D4 there), not an owner ruling, and this ticket's AC2 explicitly authorises a
  bounded rebase-retry. The narrowed requirement keeps the precondition on every attempt and forbids stale re-sends.
  Justified; no escalation needed.
- **Same-panel guard (D3).** Comparing each named panel's whole item in each named breakpoint between the previous
  base and the 409's layout catches concurrent moves/resizes/deletes (V122 strip removes the item) of named panels;
  unnamed concurrent changes come forward in the fresh base. Sound.
- **(c) POST /api/panels returns layoutVersion.** `schemas/panels/panel.schema.json:66-68` and
  `PanelProtocol.scala:66,177-193` — present on POST /api/panels and duplicate. helio-mcp's `PanelResponse` type
  has no `layoutVersion` field (grep of src/types.ts, helioApi/panels.ts: zero hits); it passes through untyped.
- **(d) 4096 cap.** Measured current lengths by registering the tools with a stub server (tsx, script in lane
  scratch): place_outputs 1603, create_content_panel 1712, update_dashboard_layout 1535, auto_layout_dashboard 1804.
  Ample headroom. Only place_outputs/create_content_panel have a cap test (placementsDescriptions.test.ts:43,70); the
  spec's "no description exceeds 4096" scenario implies a new test covering move_panels and update_dashboard_layout.
- **Red-first testability.** `layoutPreconditionSeam.test.ts` (real MCP client + stub fetch) is a ready template
  for deterministic 409 sequences; every spec scenario is expressible there. `server.test.ts` EXPECTED_TOOL_NAMES
  will force the registration update.
- **File sizes.** placements.ts 119, placementsHandlers.ts 102, writeDeletesLayout.ts 192 lines; new files planned
  separately. ~400 cap reachable.

### Verdict: REFUTE

### Change Requests

1. **D2's claim "unknown panel ids are validated by the backend (400 surfaced verbatim, nothing saved)" is false for
   `PATCH /api/dashboards/:id`.** `LayoutPolicy.resolveOnLive` → `onlyPanels(patch, panelIds)` silently DROPS any
   item whose panel is not on the dashboard and answers 200 (pinned by
   `DashboardLayoutGhostWriteSpec` "store no item for a deleted panel that the client sends back"). So
   `move_panels` naming a typo'd or deleted panel id with all four fields — or a deleted panel whose ghost item still
   sits in the stored layout, which passes the "present in breakpoint" check — returns success with the new
   `layoutVersion` while nothing moved: a silent no-op that AC1 ("moves ... the named panels") and the tool's
   contract do not allow. Revise design D2 + the spec + tasks so helio-mcp rejects (error naming the id, no PATCH)
   any named `panelId` not among the dashboard's live panels (getDashboard already returns `panels`), and/or verifies
   after the write that every named item is in the returned layout with the requested fields, surfacing a mismatch.
   Add a spec scenario ("unknown/deleted panel id → error, no PATCH") and a red-first test for it.
2. **The move_panels conflict text must not reuse `layoutConflictResult`'s wording verbatim.** Its `nextStep` says
   "call again with `expectedLayoutVersion` ... The write was not retried" (layoutConflict.ts:41-44). After a
   rebase-retry that is false (`attempts` up to 3), and the advice pushes the agent into strict mode, the opposite of
   this tool's purpose. Specify in D3 a move_panels-specific message/nextStep (e.g. which named panel changed
   concurrently, or "attempts exhausted"; re-plan against `dashboard.layout` and call `move_panels` again, version
   optional), and assert it in a test.

### Non-blocking notes

- Add `layoutVersion?: number` to helio-mcp's `PanelResponse` type (D5 relies on it).
- `getDashboard` finds the dashboard in ONE `listDashboards(200)` page and also fetches the export; a caller with
  more than 200 visible dashboards gets a false 404. Consider a lighter read for move_panels (or note the limit).
- Moving one panel makes the whole breakpoint "changed", so a stored-bad breakpoint (pre-existing overlap elsewhere)
  400s naming other panels. Worth one sentence in the description.
- Task 4.3's live seam probe needs a deterministic way to land the concurrent write between the GET and the PATCH
  (e.g. a fetch wrapper that performs the competing PATCH just before forwarding move_panels' PATCH); say so in the
  task so the probe is not timing-dependent.
- Unnamed breakpoints are ghost-stripped by the backend on any layout write (DashboardLayoutGhostWriteSpec:55); this
  does not move a live panel, so AC1 holds, but the README should not claim byte-identical unnamed breakpoints.
