## Why

The proposal review screens (dashboard, pipeline, combined and patch set) show what an agent proposes as raw JSON
blocks or JSON-ish strings, including ids, timestamps and settings that have no effect (the panel-level "Mapping"
row of HEL-1547 implies a binding the apply path never makes). A person cannot see at a glance what accepting will
actually change.

## What Changes

- Each proposed item on every review screen reads as a styled summary: what it is (a plain kind noun), its name, and
  the fields that matter, with before and after for every changed field of a patch-set update (nested config changes
  included, not "an object → an object").
- The default view never shows ids, `createdAt`/`updatedAt`/`lastUpdated`, owner/meta bookkeeping, or settings that
  have no effect: the panel-level "Mapping" row is removed from the dashboard and combined reviews (HEL-1547);
  existing-Output and existing-source references are named, never printed as ids; stale-conflict messages name the
  changed objects instead of printing ids.
- Every review screen keeps the raw JSON behind a "Show details" toggle (a real button with `aria-expanded`), with
  secrets redacted the same way the assistant's tool-step details are (HEL-2041 `redactSecrets`).
- All of this is built on the shared formatter `frontend/src/shared/resourceNames/` (HEL-2041); anything missing
  (e.g. a short readable form of a list of scalars) is added there with tests, not forked.
- helio-mcp `ProposalPanel` (`helio-mcp/src/apiTypes/panels.ts`) gains `@deprecated` JSDoc markers on the inert
  panel-level `fieldMapping`, `aggregation`, `label` and `unit` fields, mirroring the JSON schema (type-only change,
  no MCP deploy).
- The dashboard and combined review pages load the workspace's Outputs (and, combined, sources) list once through the
  existing list fetches so bound objects are named on the real handoff path; the false "Bound Output not found"
  warning is no longer shown before that list has loaded. No backend, schema or API change, and no new request on the
  pipeline-proposal review route.

## Capabilities

### New Capabilities

- `proposal-review-summary`: how every proposal review screen (dashboard, pipeline, combined, patch set) presents a
  proposed change as a readable summary, what it hides from the default view, and the "Show details" raw-JSON toggle.

### Modified Capabilities

(none: the existing review-page requirements keep their behaviour; this capability adds the presentation contract)

## Impact

- Frontend: `features/dashboards/ui/ProposalReview.tsx`, `features/proposals/ui/CombinedProposalReview.tsx`,
  `features/pipelines/ui/proposalReview/PipelineProposalSummary.tsx`, `features/patchSets/ui/PatchSetReview.tsx`
  (and their pages only to pass a name index), a new small shared review-details component and summary helpers,
  `shared/resourceNames/` additions, CSS, jest tests, one new e2e spec.
- helio-mcp: JSDoc only in `src/apiTypes/panels.ts`.
- Routes touched for data loading: `/proposals/review` and `/combined-proposals/review` (one existing list fetch each
  when idle). The pipeline-proposal review route (HEL-2154's intermittent error state) gets no new request.
