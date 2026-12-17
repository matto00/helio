# HEL-1588: Panel PATCH ignores an image panel's caption change (returns 200, keeps the old caption)

## Description

Found while building the landing-page replicas (HEL-1562). helio-mcp's `update_panel` documents the image `config`
fields as a per-field partial merge, with `caption` patchable ("`caption` clears on `null` OR a blank/whitespace
string"). In practice a new caption is silently dropped.

### Steps to reproduce (local, 2026-10-13)

1. Create an image panel with `config: {imageUrl: A, caption: "Old caption", imageFit: "cover"}`.
2. `update_panel` (or `PATCH /api/panels/:id` directly) with `config: {imageUrl: B, caption: "New caption", imageFit: "cover"}`.
3. Read the panel back (`GET /api/dashboards/:id/export`).

**Observed:** `200`, and `imageUrl` is `B`, but `caption` is still "Old caption". Reproduced through both MCP and REST.
**Expected:** `caption` is "New caption". Workaround used: delete the panel and create a new one.

## Acceptance criteria

- [ ] `PATCH /api/panels/:id` with an image `config.caption` string updates the stored caption. `null` or blank clears
  it, as documented. An absent `caption` leaves it unchanged.
- [ ] A backend test covers set, clear and leave-unchanged for `caption`, alongside the existing `imageUrl`/`imageFit`
  cases.
- [ ] If the root cause is shared with other content-panel fields, they are fixed or listed as checked in the PR.

origin_kind: followup
origin_ticket: HEL-1562
