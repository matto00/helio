# HEL-2042: Proposal review shows JSON blocks instead of a readable summary

## Description

Proposal entries show up as JSON blocks, including noise like created-at fields and ids. It's hard to see what a
proposal will actually change.

Parent epic: HEL-2037 (assistant). Absorbs HEL-1547 (Proposal Review UIs show an inert panel-level fieldMapping as a
"Mapping" row).

## Acceptance criteria

- [ ] Each proposed change reads as a styled summary: what it is, its name, and the fields that matter, with before
      and after where something changes.
- [ ] Noise is filtered out of the default view: created-at and updated-at fields, ids, and settings that have no
      effect (such as the panel-level "Mapping" row from HEL-1547).
- [ ] The raw JSON is still available behind a "Show details" toggle.
- [ ] Works for every proposal kind: dashboard, pipeline, combined and patch.
- [ ] Uses the shared name and field formatter from the tool-call ticket (HEL-2041, `frontend/src/shared/resourceNames/`).

## Agent notes (from the ticket)

- `frontend/src/features/patchSets/ui/PatchSetReview.tsx` renders before/after with `JSON.stringify(value, null, 2)`.
- Other review screens: `features/proposals/ui/CombinedProposalReview.tsx` and the dashboard and pipeline proposal
  reviews.
- Carried over from HEL-1547: the "Mapping" row lives in `features/dashboards/ui/ProposalReview.tsx` (now ~163-169)
  and `CombinedProposalReview.tsx` (~41-45). Also still open from HEL-1440: `@deprecated` markers on `ProposalPanel`
  in helio-mcp (the file moved: now `helio-mcp/src/apiTypes/panels.ts:125`, not `src/types.ts`).

## HEL-1547 (absorbed)

HEL-1440 marks the panel-level proposal fields `fieldMapping`/`aggregation`/`label`/`unit` as deprecated and ignored
(the proposal apply path emits only `{outputId}` for an output panel; that config lives on the Output). The in-app
review screens still show the human a panel's `fieldMapping` as a "Mapping" row, which implies a binding that is
never applied. Also outstanding: `helio-mcp` `ProposalPanel` doc comment / `@deprecated` markers.
