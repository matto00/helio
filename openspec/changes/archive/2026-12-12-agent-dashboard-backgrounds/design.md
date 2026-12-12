## Context

- Canvas contract: `schemas/dashboards/dashboard-appearance.schema.json#/$defs/canvas` (gradient | texture | image).
  Server decode: `DashboardServiceValidation.decodeCanvas` (strict, `400` naming the field, stops lowercased).
  Ownership: `DashboardCanvasUploadGuard.check(canvas, dashboardOwner)` (HEL-2083 D2), wired in `DashboardService`
  (`canvasGuard`) and `DashboardWrites`. PATCH appearance is REPLACE: an appearance without `canvas` clears it.
- helio-mcp `update_dashboard` (`helio-mcp/src/tools/writeEdits.ts` registration, handler and description in
  `helio-mcp/src/tools/scheduleTools.ts`) takes `appearance: strictObject({background, gridBackground})`, so today a
  colour-only call silently CLEARS a stored canvas (bug in shipped behaviour).
- `DashboardProposal(dashboardName, panels)` (`DashboardProposalProtocol.scala:63`) has no appearance;
  `DashboardProposalService.apply` = `dashboardService.create` + panels + `applyLayout` (`dashboardService.update`),
  rolled back by `deleteInternal`. `CombinedProposalService` nests a `DashboardProposal`. MCP proposal tools:
  `helio-mcp/src/tools/proposal.ts`, `combinedProposal.ts`.
- Patch-set dashboard updates already decode `UpdateDashboardRequest` (canvas included) and go through
  `DashboardService.update`; `PatchSetUndoInverse`/`PatchSetApplyRollback` carry the canvas;
  `DashboardCanvasPathsSpec` and `DashboardImageCanvasRestoreSpec` exist. MCP `patch` is `z.record(z.unknown())`.
- There is no authenticated `GET /api/dashboards/:id`; helio-mcp's `getDashboard` composes the list record.

## Goals / Non-Goals

**Goals:** agents set/keep/clear all three canvas kinds via MCP and proposals with the PATCH route's exact decode and
ownership check; the colour-only MCP call keeps the canvas; proof of the foreign-upload refusal via MCP and proposal;
a canvas seam test for helio-mcp.

**Non-Goals:** changing PATCH semantics, a background editor in the proposal review (D2b only carries the field
through), the NL authoring prompt, the share view; rebuilding/deploying the helio-mcp dist; an agent upload route.

## Decisions

**D1 — One server-side appearance check.** Add to `DashboardService` a method (e.g.
`checkAppearance(payload: DashboardAppearancePayload, owner: UserId): Future[Either[ServiceError, Unit]]`) that runs
exactly the PATCH path's appearance normalisation (`DashboardServiceValidation`'s appearance/`decodeCanvas`) then
`canvasGuard.check(..., owner)`, mapping a refusal to the same `400` the PATCH route returns. Proposal validate calls
it; apply persists through `DashboardService.update` (which runs the same code again at write). No second decoder,
no second guard. Alternative rejected: decoding the canvas in `DashboardProposalService` (divergent copy).

**D2 — Proposal wire.** `DashboardProposal` gains `appearance: Option[DashboardAppearancePayload] = None` (the PATCH
payload type, canvas raw `JsValue`); schema `dashboard-proposal.schema.json` gains optional
`"appearance": {"$ref": "dashboard-appearance.schema.json"}`, so a proposal appearance REQUIRES both `background` and
`gridBackground` and has `additionalProperties: false`, exactly the PATCH contract. `validateStructure` refuses a
proposal appearance missing either colour with a `400` naming it (the payload type has them as `Option`). `validate` runs `checkAppearance` with
`user.id` (the dashboard will be created for the caller) after structure and before panel dry-runs; `apply` sends the
appearance in the post-create `update` (merged into the layout update; when there is no layout, an appearance-only
update), and any failure rolls back with `deleteInternal` exactly like a layout failure. `CombinedProposalService`
runs the same check BEFORE its pipeline phase writes anything (next to `validateSourceBindings`). A proposal without
`appearance` is byte-for-byte unchanged in behaviour. The NL authoring prompt is not changed.

**D2a — Workspace assistant `propose_dashboard` (skeptic CR1).** `scripts/check-schema-drift/assistant-parity.mjs`
requires `AssistantProposalDashboardSchemas.DashboardProposalSchema`'s properties to equal the schema's. Decision: the
assistant tool schema GAINS `appearance` (same shape), because the assistant is an agent and the ticket is "agents set
backgrounds via dashboard proposals". `AssistantToolExecutor.executeProposeDashboard` already decodes
`DashboardProposal` and calls `dashboardProposalService.validate`, so it inherits D1's check with no extra code. The
drift gate is named in task 4.9.

**D2b — In-app review carries the appearance (skeptic CR2, option a).** `ProposalReview.tsx` rebuilds an accepted
proposal as `{dashboardName, panels}` and `frontend/src/features/dashboards/types/proposal.ts` has no `appearance`, so
an assistant/authoring proposal with a background would apply WITHOUT it, silently. Decision: the frontend proposal
type gains optional `appearance` (and canvas type, reusing the existing frontend canvas type from HEL-2029/2083), and
the dashboard and combined review accept paths pass it through unchanged. No new editing UI: the review shows one
plain line ("Includes a custom background") when present. This amends the "no web UI change" non-goal to "no new
background editor in the review". A jest test pins: accept forwards `appearance` byte-equal; no `appearance` key when
the proposal has none.

**D3 — MCP update_dashboard.** The zod `appearance` becomes
`strictObject({background, gridBackground, canvas: canvasSchema.nullable().optional()})` where `canvasSchema` is a
`z.discriminatedUnion("kind", [...])` of three `strictObject`s mirroring `$defs/canvas` (hex pattern, 2..3 stops,
direction/texture/fit enums, lowercase-UUID pattern). Handler semantics:
- `canvas` present (object) → sent as is.
- `canvas: null` → appearance sent WITHOUT `canvas` (server clears).
- `canvas` key absent → the handler reads the dashboard's current appearance from the LIST RECORD only (no
  `/export`, no `getDashboard`): it pages `listDashboards` (with `include=shared`, as the existing list read does)
  until it finds the id or reaches `total`, then resends that record's `canvas` (if any). If the record is NOT found
  the tool FAILS CLOSED: it returns an error and sends NO PATCH (never a canvas-less appearance that would clear).
  (`getDashboard` reads only the first 200 and also calls `/export`; skeptic CR3.) Decided over "document the clear": silent destruction of a
  user-set background by a colour tweak is the bug the driver named. Residual: read-then-write is not atomic; a
  concurrent web edit between the two can be overwritten (last writer wins, same as every PATCH). Stated in the
  description.
The description (in `scheduleTools.ts`) says all of the above in plain words and stays within the
`mcp-tool-description-cap` limit. MCP proposal / combined-proposal zod gains the same optional `appearance` (shared
`canvasSchema` exported from one new small module, e.g. `helio-mcp/src/tools/dashboardCanvasSchema.ts`), and the
forwarding is carried end to end: `proposeDashboardHandler` (today `(api, dashboardName, panels)`), `api.applyProposal`,
`applyCombinedProposalHandler` and helio-mcp's `DashboardProposal` type in `apiTypes`. The zod mirror is never
stricter than the server: hex stops accept upper and lower case (`^#[0-9a-fA-F]{6}$`); `uploadId` is lowercase-only
as in the schema.

**D4 — Ownership refusal proof.** Server: route specs prove validate-proposal and apply-proposal with a foreign
upload (and a missing id) answer `400` with `DashboardCanvasUploadGuard.Message`, and apply leaves no dashboard row
and no panel. MCP: a handler test proves the foreign-image body is sent unchanged and a `400` surfaces as a tool
error; plus a LIVE probe (evidence transcript) running the helio-mcp handler from source (tsx/ts-node, not dist)
against the lane backend with a PAT of user A naming user B's upload: `400`, stored appearance unchanged.

**D5 — Undo path.** Patch-sets are the agent's undo-able proposal path. Extend (or confirm, with a mutation) specs so
gradient, texture AND image each: preview → apply → undo restores prior (including "no canvas"), and a foreign image
refuses the whole set. Only add code if a gap is found.

**D6 — Seam.** A helio-mcp test reads `shared-test-fixtures/dashboard-background/*.json` (by path from the repo root,
as other helio-mcp seam tests do) and for every fixture carrying a canvas: zod parses it and the PATCH body built by
the handler deep-equals it. Negative rows: unknown kind, 1 and 4 stops, extra key, uppercase/non-UUID uploadId are
rejected by zod. Server side is already pinned by `DashboardBackgroundSeamSpec`; add proposal-apply rows there or in a
sibling spec so the stored canvas from an applied proposal equals each fixture.

## Risks / Trade-offs

- Read-modify-write race in D3 (stated; last writer wins).
- zod mirror can drift from the JSON schema: the seam test's negative rows plus the fixtures pin it.
- `scripts/check-schema-drift/assistant-parity.mjs` compares the assistant tool schema with the proposal schema:
  both gain `appearance` in the same commit (D2a).

## Planner Notes

- Self-approved: D3 "keep" semantics (driver allowed either; keep is safer), merging appearance into the layout
  update, no authoring-prompt change.
- Files likely near the limit: `DashboardService.scala` (325) — keep `checkAppearance` small or place it in
  `DashboardServiceValidation`/`DashboardWrites`; any file pushed past ~400 lines is split in this change.
