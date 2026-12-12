# HEL-2084: Let agents set dashboard backgrounds via helio-mcp and dashboard proposals

## Description

HEL-2029 added per-dashboard backgrounds (gradients and textures), but only the web UI can set them. This ticket lets
agents set the background too, through helio-mcp `update_dashboard` and through dashboard proposals.

It is estimated at about 1–2 Concertino rounds. The owner chose to make it a standalone ticket on 2026-12-11.

Agent notes: Contract: `schemas/dashboards/dashboard-appearance.schema.json`. Validate the same way the PATCH route
does. Add a seam test so the MCP tool and the server agree on the shape. The helio-mcp dist is not rebuilt by a merge.

## Acceptance Criteria (from the ticket plus the driver brief, owner ruling 2026-12-11)

1. helio-mcp `update_dashboard` can set a canvas of each of the three kinds (gradient, texture, image — HEL-2083
   added `{"kind":"image","uploadId","fit":"cover"|"contain"}`) and can clear it.
2. Dashboard proposals can carry a background: validate, apply, and the undo-able agent path (refinement patch-set
   apply + undo) are covered for all three kinds.
3. Every agent path reuses the SAME server validation and the SAME upload-ownership check the PATCH route uses. An
   agent can never point a background at an upload its user (the dashboard owner) does not own; that refusal is
   proven through MCP and through a proposal.
4. An MCP `update_dashboard` call that changes only colours does not silently clear an existing background (decided:
   it keeps it), and the tool contract says so plainly.
5. A seam test pins helio-mcp's canvas wire to `shared-test-fixtures/dashboard-background/` and
   `schemas/dashboards/dashboard-appearance.schema.json`.
6. helio-mcp dist is not rebuilt and MCP is not deployed; tests run against source.
7. Any file this change creates or grows past ~400 lines is split in this change.
