## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD b5380d7c1e177f0e8a0b8c5244a04ef13feb00ea (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Proposal apply's owner is the caller: TRUE.** `DashboardProposalService.createAll` -> `dashboardService.create(..., user)`
  -> `DashboardWrites.insertNew` sets `ownerId = user.id`. So running `canvasGuard.check(..., user.id)` at validate is the
  right owner, and apply's later `dashboardService.update` re-runs the guard against `existing.ownerId`, which is the same
  user (`DashboardWrites.applyUpdate`, line 52).
- **Apply rollback exists: TRUE.** Both a panel failure and a layout-update failure call `deleteInternal`
  (`DashboardProposalService.scala` createAll). Merging appearance into that update inherits the rollback.
- **Combined proposals: claim holds.** `CombinedProposalService.validate` and `.apply` both call
  `validateSourceBindings` before any pipeline write (apply: line ~112, before `pipelineProposalService.apply`). The
  dashboard phase calls `dashboardProposalService.apply`, which calls `validate`, so a check added there also runs at
  combined apply. "Next to validateSourceBindings" lands in both places.
- **List record carries the canvas: TRUE.** `DashboardRoutes` list -> `DashboardResponse.withRole` ->
  `DashboardAppearanceResponse.fromDomain` writes `canvas = appearance.canvas.map(DashboardCanvas.encode)` (full
  encode: kind, uploadId, fit), for owner, editor and viewer rows (also HEL-2083 design table, line 123).
- **Keep-read for an editor grantee: SOUND.** The guard checks against the stored owner, not the caller. An editor
  re-sending the owner's image canvas passes because the owner owns the upload. Uploads are deleted only by the owner's
  account cascade (HEL-2083 design, line 106), so a stale-upload resend that refuses is not a practical case.
  **Viewer:** the PATCH is `403` whatever the keep-read finds, so the tool shows an error. That is acceptable.
- **Keep-read lookup: NOT sound as written.** See CR3. `HelioApiDashboards.getDashboard`
  (`helio-mcp/src/helioApi/dashboards.ts:55`) reads only `listDashboards()` = `limit 200, offset 0`, and then also calls
  `/export` (or `/panels` for a viewer).
- **The shipped clear bug is real.** `update_dashboard`'s zod is `strictObject({background, gridBackground})`
  (`writeEdits.ts:167`), and PATCH appearance is replace (`normalizeAppearance`: absent canvas = None). A colour-only call
  today wipes a stored canvas.
- **MCP propose path goes through the server: TRUE.** `proposeDashboardHandler` calls `api.validateDashboardProposal`
  (`POST /api/dashboards/validate-proposal`) first, so the server check covers MCP propose too. The handler signature is
  `(api, dashboardName, panels)`, so forwarding `appearance` also needs handler and type changes, not only zod (see note).
- **Patch-set coverage claim: accurate but unit-level.** `DashboardCanvasPathsSpec` covers the undo inverse, the rollback
  inverse, the preview validation and the conflict equality for gradient, texture, image and none, and goes no further
  than `DashboardServiceValidation`. `DashboardImageCanvasRestoreSpec` covers the rollback/undo refusal of a seeded
  foreign upload. Neither covers an end-to-end forward apply then undo through the patch-set routes. The design states
  this fairly ("extend or confirm"), and task 4.4 plans the end-to-end coverage. No overclaim.
- **Patch-set forward path:** `PatchSetApplyForward.scala:44` -> `dashboardService.update`, so the guard runs on forward
  apply. Preview only decodes (no guard). The spec asserts the refusal at apply only, which is consistent.
- **mcp-tool-description-cap:** CAP = 4096 (`toolDescriptionCap.test.ts:12`). The current `UPDATE_DASHBOARD_DESCRIPTION`
  is about 1.1k characters, so there is room. Not a risk.
- **Missed surfaces.** These are the ones that drive CR1 and CR2:
  - `scripts/check-schema-drift/assistant-parity.mjs:51-54` requires the property set of
    `AssistantProposalDashboardSchemas.DashboardProposalSchema` (today only `dashboardName` and `panels`,
    lines 137-141) to EQUAL the top-level properties of `dashboard-proposal.schema.json`. Adding `appearance` to the
    schema alone turns the drift gate (pre-commit and CI) red. The design never mentions the workspace assistant's
    `propose_dashboard` tool. Its executor (`AssistantToolExecutor.executeProposeDashboard`) decodes
    `DashboardProposal` and calls `dashboardProposalService.validate`.
  - Frontend `ProposalReview.tsx:84` rebuilds the accepted proposal as `{ dashboardName: name.trim(), panels }`, and the
    type `frontend/src/features/dashboards/types/proposal.ts` has no `appearance`. Any authoring or assistant proposal
    that carries an appearance and goes through in-app review is applied WITHOUT its background, silently. The design
    says "a model-emitted appearance would pass through the same validate". It would pass validate, then be dropped at
    apply.
  - `DashboardAuthoringParsing` (`convertTo[DashboardProposal]`), `AuthoringConversationTurns` (persisted proposals) and
    `FirstRunPlanner` (positional `DashboardProposal(name, panels)`) all compile and round-trip with an
    `Option[...] = None` field. No action needed.
  - `combined-proposal`, `authoring-conversation` and `dashboard-authoring-response` schemas `$ref` the dashboard proposal
    schema, so they follow automatically.

### Verdict: REFUTE

The core server design (D1/D2: one check, the PATCH decoder, the guard against the caller, who is the owner) is sound.
So is the MCP set/clear wire (D3/D6). Three gaps would cause a red gate, a silent background loss, or a regression for
existing callers. The design must settle them before execution.

### Change Requests

1. **Decide the workspace assistant's `propose_dashboard` tool schema, and add a task for it.**
   `check-schema-drift/assistant-parity.mjs` will fail as soon as `dashboard-proposal.schema.json` gains `appearance`,
   unless `AssistantProposalDashboardSchemas.DashboardProposalSchema` gains it too, or the parity surface gets an
   explicit, justified exclusion. State which one in design.md (a Decision, not a Risk with "may"), add it to tasks.md
   §2, and name the drift gate in 4.9. If the assistant schema gains `appearance`, the assistant can propose
   backgrounds, so CR2 applies in full.
2. **State what happens to a proposal's `appearance` on the in-app review/apply path.** `ProposalReview.tsx:84` drops
   every field except `dashboardName` and `panels`, and `types/proposal.ts` has no `appearance`. Choose one and write it
   down:
   (a) carry `appearance` through the frontend type and review accept (both dashboard and combined review). That breaks
   the "no web UI change" non-goal, so amend it.
   (b) keep the web path unchanged and guarantee no model-facing surface advertises `appearance` (authoring prompt
   unchanged, assistant tool schema excluded per CR1), with a stated residual that an in-app-reviewed proposal applies
   without a background.
   Either way, add a test that pins the chosen behaviour. A silent drop, with nobody having decided it, is the same class
   of defect this ticket fixes in `update_dashboard`.
3. **Specify the keep-read lookup in D3 and make it fail closed.** Reusing `getDashboard` (or one `listDashboards()`
   page) finds only the first 200 dashboards. It also makes an unneeded `/export` call. Today a colour-only
   `update_dashboard` on, say, the 250th dashboard succeeds; under this design it would 404. Required:
   - the keep-read pages `listDashboards` (with `include=shared`, as now) until it finds the id or reaches `total`, or
     uses another named bounded read;
   - when the record is not found, the tool returns an error and sends NO PATCH (never a canvas-less appearance that
     clears);
   - it reads the list record only (no `/export`).
   Add handler tests to 4.5: found on page 2 keeps the canvas; not found sends no PATCH and returns an error.

### Non-blocking notes

- Task 3.3 says "tool schemas". The forwarding also needs `proposeDashboardHandler(api, dashboardName, panels)`,
  `api.applyProposal`, `applyCombinedProposalHandler` and helio-mcp's `DashboardProposal` type
  (`apiTypes`) to carry `appearance`. Name them so the zod change is not done alone.
- The schema accepts uppercase hex stops (`^#[0-9a-fA-F]{6}$`) and the server stores them lowercase. The zod mirror must
  accept uppercase stops too; don't let "mirror" turn into "stricter than the server". `uploadId` is lowercase-only in
  the schema, so rejecting uppercase there is correct.
- For the proposal schema, prefer `"appearance": {"$ref": "dashboard-appearance.schema.json"}` over a hand-copied
  object, so `background`/`gridBackground` required-ness and `additionalProperties: false` match the PATCH contract
  exactly. Say whether a proposal appearance requires both colours (the PATCH payload type has them as `Option`).
- tasks.md lists the helio-mcp group under a stray `### Frontend` heading. Fix it, or use it for the CR2 work.
- The keep-read race (last writer wins) is stated, and that is fine.

## Verdict: REFUTE
