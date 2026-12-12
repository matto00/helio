## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD b5380d7c1e177f0e8a0b8c5244a04ef13feb00ea. The planning artifacts are untracked in the change dir.
I read ticket.md, proposal.md, design.md, tasks.md, specs/agent-dashboard-backgrounds/spec.md and skeptic-design-1.md,
and checked each against the code.

### Round-1 change requests: each one is addressed

1. **CR1, assistant `propose_dashboard` drift parity: ADDRESSED.** D2a is now a Decision, not a Risk:
   `AssistantProposalDashboardSchemas.DashboardProposalSchema` (lines 137-143, today only `dashboardName`/`panels`)
   gains `appearance`. Task 2.5 does the schema change, 5.4 tests the foreign-image refusal through the assistant,
   and 5.11 names check-schema-drift (assistant parity). I confirmed `assistant-parity.mjs` compares the top-level
   property-name sets of `DashboardProposalSchema` and `dashboard-proposal.schema.json`, so adding the property on
   both sides in the same commit keeps that gate green. `AssistantToolExecutor.scala:280` decodes `DashboardProposal`
   and calls `validate`, so it inherits D1's check.
2. **CR2, in-app review dropping appearance: ADDRESSED with option (a).** D2b, tasks 4.1/4.2 and test 5.8, and the
   non-goal is amended. Ground truth:
   - `frontend/src/features/dashboards/ui/ProposalReview.tsx:84` rebuilds `{dashboardName, panels}`. That is the real
     drop site, and D2b fixes it.
   - The combined path (`CombinedProposalReviewPage.tsx:84-87`, `applyCombinedProposal(proposal)`, and
     `resolveCombinedConnectorRef` at `unresolvedConnectorRefs.ts:158-166`) already forwards the whole object by
     spread. Only the type (`types/proposal.ts:56-59`) is missing the field, and 5.8 pins the behaviour.
   - The assistant handoff (`ProposalHandoff.tsx:39`, `proposalExtraction.ts`) passes the tool input through
     unmodified, so the review receives the appearance.
   - The frontend canvas type to reuse exists: `DashboardCanvas` in `features/dashboards/types/dashboard.ts`
     (`canvas?: DashboardCanvas`, lines 30-40). D2b's "reusing the existing frontend canvas type" is accurate.
3. **CR3, keep-read paging and fail-closed: ADDRESSED.** D3 now pages `listDashboards` with `include=shared` until the
   id is found or `total` is reached, reads the list record only (no `/export`, no `getDashboard`), and on not-found
   returns an error and sends no PATCH. The spec has a "Colour-only keep-read fails closed" requirement with both
   scenarios, and test 5.6 covers page 2 and not-found. Ground truth: `HelioApiDashboards.listDashboards(limit, offset)`
   (`helio-mcp/src/helioApi/dashboards.ts:26`) takes an offset and returns `Paged` with `total`, and the existing
   `listAllPanels` loop in the same file is a ready pattern.

The round-1 non-blocking notes are also folded in:
- The handler, API and type forwarding is named (D3, task 3.4).
- Uppercase hex stops are accepted.
- The proposal uses `$ref` to `dashboard-appearance.schema.json`. I confirmed that schema's `required` is
  `[background, gridBackground]` with `additionalProperties: false`, and that sibling schemas `$ref` by full `$id`.
- The stray `### Frontend` heading is fixed.

### New checks

- **Apply when a proposal has no panels or no layout.** `DashboardProposalService.applyLayout` returns early with no
  `update` when `layout.lg.isEmpty`. D2 handles this explicitly ("when there is no layout, an appearance-only update"),
  under the same `deleteInternal` rollback. The server allows an empty-panel proposal (`validateStructure` does not
  refuse it), so this branch is reachable and the design covers it.
- **Single decoder and single guard.** `DashboardServiceValidation.normalizeAppearance`/`decodeCanvas` (lines 139-152)
  and `DashboardCanvasUploadGuard.check(canvas, owner)` are the PATCH path's code. `DashboardWrites.applyUpdate:52`
  re-runs the guard at write against `existing.ownerId`, and the apply caller is that owner. D1 adds no second copy.
- **Combined apply rollback.** `CombinedProposalService.applyDashboardPhase` rolls the pipeline back on any dashboard
  apply failure (lines 149-150), so a check that only fires inside `dashboardProposalService.apply` still leaves
  nothing behind.
- **Other `DashboardProposal` consumers.** FirstRunPlanner (positional two-argument construction),
  DashboardAuthoringParsing, AuthoringConversationTurns and the assistant executor all compile unchanged with an
  `Option[...] = None` third field. The authoring prompt is unchanged, so the authoring model does not emit the field.
- **No placeholders.** No TODO or TBD. Each task has a matching test row, and 5.10 lists the mutations.

### Verdict: CONFIRM

### Non-blocking notes (for the executor)

1. **Keep validate and apply in step for a combined proposal's colour-presence rule.** D2 puts the "both colours
   required" refusal in `DashboardProposalService.validateStructure`. `CombinedProposalService` has its own
   `validateDashboardStructure` (lines 87-96), used by both combined validate and combined apply, and that copy would
   not see the rule. Combined validate could then pass a proposal that combined apply refuses after the pipeline is
   written (it is rolled back, but that is the validate/apply mismatch HEL-1638 removed). Put the colour-presence check
   inside D1's shared `checkAppearance`, which combined runs before its pipeline phase, or into combined's structure
   check too. Add one 5.3 row: a combined proposal with a missing colour is refused at validate.
2. **The assistant tool schema needs a real inline shape.** Claude tool `input_schema` cannot `$ref` the repo schema,
   and `assistant-parity.mjs` checks only top-level property names. A bare `appearance: {type: object}` would pass the
   gate while telling the model nothing. Inline `background`, `gridBackground` and the three canvas variants
   (`anyOf`/`oneOf`) in `AssistantProposalDashboardSchemas`.
3. **Watch the file-length limit.** `AssistantProposalDashboardSchemas.scala` is 144 lines and `DashboardService.scala`
   is 325. The planner note already plans to keep `checkAppearance` small. If an inline canvas schema grows the
   assistant schemas file a lot, put it in a small sibling object.
4. **Test the combined review's "Includes a custom background" line.** Task 4.2 says "Review shows" without naming
   which review. The combined review renders the dashboard half with its own JSX (`CombinedProposalReview.tsx:134+`,
   not `ProposalReview`), so cover that line there too, or say it is dashboard-review-only.
