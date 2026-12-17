## Context

See proposal.md (Why). Current state on main (2a037e2bb), read from the tree:

- `ImagePanelConfig.Patch.decode` (`backend/src/main/scala/com/helio/domain/panels/ImagePanel.scala`) already decodes
  `caption` as a two-level patch: absent = `None` (leave), `null`/blank = `Some(None)` (clear), non-blank =
  `Some(Some(s))` (set). `ImagePanel.applyPatch` applies it. The domain layer is correct.
- `PanelRowMapper.domainToRow` maps `config.caption` to `PanelRow.imageCaption`, and `rowToDomain` reads it back.
- `PanelRepository.configColumnsOf` / `configColumnValuesOf` list ten typed-config columns. `image_caption` is not one
  of them. `PanelPatchOps.applyPatchWithLayout` (single PATCH) and `PanelMutationRepository` (batch config patch,
  ~line 156) both write exactly that tuple. Both then read the row back, so (per skeptic-design-1) the 200 body
  shows the OLD caption too; there is no existing route-level caption PATCH test, which is why this was never seen.
- Its doc comment already records the same failure for `output_id` (HEL-909), `form_config` (HEL-1083),
  `output_controls` (HEL-1189) and `group_config` (HEL-2028). Each was fixed by hand; nothing stops the next one.

## Goals / Non-Goals

Goals: store caption set / clear / leave-unchanged on PATCH and batch config patch; a guard that makes a missing
typed-config column fail a test; a checked list of every other content-panel field (AC3).

Non-goals: changing the decode semantics (they already match the helio-mcp documentation), the appearance merge
(HEL-1566), the batch route code, the frontend, or a migration.

## Decisions

### D1. Add `image_caption` to the shared typed-config tuple

Add `r.imageCaption` / `row.imageCaption` to `configColumnsOf` / `configColumnValuesOf` (10 -> 11 elements; Slick
tuple shapes support up to 22). This fixes both write paths at once because both use the shared definition, which is
the design intent of HEL-296. Rejected: a separate caption write in `PanelPatchOps` only -- it would leave batch
broken and re-split the two paths.

Batch-update route note (driver brief): the batch config-patch path's behaviour changes (it now stores the caption).
No code in the batch route or `PanelMutationRepository` changes. HEL-2171 is frontend-only state; no overlap expected.

### D2. Structural guard test over the panels table

Add a backend unit spec that derives the panels table's column names from the Slick table definition
(`PanelTable`'s `*` projection / `baseTableRow` column list) and asserts that every column outside an explicit,
named non-config allow-list (id, dashboard_id, title, created_by, created_at, last_updated, appearance, owner_id,
kind) appears in `configColumnsOf`. It must fail red on main with `image_caption` named in the message. Mutation:
remove any other column (e.g. `group_config`) from the tuple -> red. If the Slick API in use cannot enumerate columns
reliably, fall back to an explicit expected-column list compared against `configColumnsOf` plus a `PanelRow`
field-count check (`productArity`), and state the fallback in the PR.

### D3. Behaviour tests read the store, never only the PATCH body

The red/green evidence is a route-level spec over the real HTTP route and a real (lane-private) DB: create an image
panel with a caption, PATCH, then read back with a fresh GET (and/or `GET /api/dashboards/:id/export`, the ticket's
read). Cases: set (replace "Old caption" -> "New caption" together with imageUrl/imageFit, the ticket's exact repro),
leave-unchanged (absent), clear with `null`, clear with blank `"   "`. Same set+null-clear cases through
`POST /api/panels/updateBatch` with `fields: ["config"]`. Extend the existing image PATCH spec that holds the
`imageUrl`/`imageFit` cases if one exists (AC2 "alongside"), else add a new spec beside it; any file grown past ~400
lines is split in this PR.

### D4. Seam with helio-mcp

helio-mcp's `writeEdits.ts` documents "`caption` clears on `null` OR a blank/whitespace string"; the backend decode
already clears on both. The executor checks that helio-mcp forwards `caption` unchanged (no client-side strip or
omission of blank/null) by reading `helio-mcp/src/helioApi/panels.ts` AND the tool layer
`helio-mcp/src/tools/writeEdits.ts` (its input schema and any normalisation before the API call). If it forwards unchanged, the REST route spec
is the real-wire seam and no MCP change is needed. If it does not, raise it -- do not change helio-mcp silently.

### D5. AC3 sweep -- other content-panel fields

Each of these is checked against the same root cause (computed by the patch, absent from the tuple) and listed in the
PR as fixed or checked: markdown `content`; text `content`; image `imageUrl`, `imageFit`; divider `orientation`, `weight`, `color`;
form `form_config`; group `group_config`; output placement `output_id`, `output_controls`. Static read says all are
in the tuple, so they are "checked"; D2's guard makes that claim mechanical. Also check `chart_annotation` (V59):
it is not on `PanelTable` (chart annotation moved into output config, V94/V117), so it is not a panel column today.
The PR also lists the other write paths checked (skeptic-design-1): duplicate (whole row), create / batch create /
snapshot restore (insert every column), group membership (`group_config` only), patch-set apply/undo (via PATCH),
proposal apply (via create). `PanelRepository.scala` is 388 lines on main: keep it at or under ~400 (also fix the
tuple doc comment's stale `PanelRepository.replace` reference -> the single-panel PATCH path).

### D6. API contract doc

No endpoint behaviour changes beyond what is already documented. The executor reads
`.claude/skills/helio-api-contract/SKILL.md`'s PATCH / updateBatch entries; if they say nothing about caption, or say
something wrong, correct them; otherwise leave the file.

## Risks

- Existing specs may assert only the PATCH response body for caption, which is why the bug survived; D3 avoids it.
- Shared dev DB: all DB-backed tests and servers run against the lane-private DB `helio_hel1588`.

## Planner Notes

- No migration (the `image_caption` column exists since V59). V166 is reserved for this lane only if one is needed.
- Self-approved: D2's guard is in scope because it is the minimum that makes AC3's "checked" claim verifiable.
