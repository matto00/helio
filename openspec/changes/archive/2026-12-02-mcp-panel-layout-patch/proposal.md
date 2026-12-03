## Why

Agents building dashboards through helio-mcp must send the COMPLETE panel list of a breakpoint to move or resize one
panel (`update_dashboard_layout`), with a `layoutVersion` that every panel create/delete invalidates, so builds hit 409s
and end in large, fragile layout writes (HEL-1768). New panels also land at the bottom at a default size, and
`create_content_panel` has no size input at all (HEL 1767, folded in by owner pairing).

## What Changes

- New MCP tool `move_panels`: patch semantics for layout. Names panels with any of `x`/`y`/`w`/`h` for one breakpoint
  (default `lg`) or several (`layouts`); every other panel and breakpoint keeps its stored placement. helio-mcp reads
  the live layout, applies only the named changes, and writes with the read `layoutVersion` as the precondition. On a
  409 it re-applies the same named changes to the conflict's current layout and retries, at most 3 attempts in total,
  unless a panel it names changed concurrently (then it surfaces `layout_conflict`). An optional
  `expectedLayoutVersion` makes the call strict (one attempt, no retry). Returns the dashboard with its new
  `layoutVersion`.
- `create_content_panel` gains optional `w`/`h`: when given, a follow-up `auto_layout_dashboard` sizes the new panel
  (same composition as `place_outputs`). The result carries the panel and `layoutVersion`.
- `place_outputs`, `create_content_panel` and `update_dashboard_layout` descriptions point at `auto_layout_dashboard`
  and `move_panels`.
- README layout section documents `move_panels`.

## Capabilities

### New Capabilities

### Modified Capabilities
- `mcp-panel-composition-tools`: adds `move_panels` and `create_content_panel` sizing; narrows "layout tools never
  retry" so `move_panels` may rebase-retry only its own named changes.

## Impact

helio-mcp only (`src/tools/`, `src/helioApi/`, README). No backend route, schema or migration change: the existing
`PATCH /api/dashboards/:id` layout CAS and `POST /api/dashboards/:id/auto-layout` are reused.

## Non-goals

- A server-side per-panel layout patch route (not needed: see design.md D1).
- "Place after panel X" on `create_content_panel` (use `move_panels` after creating).
- HEL-1553 (typing the batch `layoutVersion`, a precondition on `place_outputs`' pack) and HEL-1958 (form rules in
  `create_content_panel`'s description).
- HEL-730 (the per-breakpoint layout storage model).
