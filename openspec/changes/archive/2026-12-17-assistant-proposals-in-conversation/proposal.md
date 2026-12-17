## Why

An assistant proposal is reviewed on a separate screen fed by router state: a refresh loses it, and the conversation
never records whether it was applied or rejected (HEL-692). The owner ruled (2026-12-14) that proposals live in the
conversation, and split the work: this change is Part A; HEL-2156 is Part B.

## What Changes

- New table `assistant_proposal_outcomes` (V162, FORCE RLS): one outcome per `(conversation, tool_use id)`.
- New routes `POST /api/assistant-conversations/:id/proposals/:toolUseId/apply` and `.../reject` for all four
  kinds. Apply claims the outcome before any write, so it runs once under double click, two tabs and refresh; a retry is
  offered only when nothing was written; the outcome records links to what changed.
- Every conversation response carries `proposalOutcomes`.
- Dashboard and patch-set proposals get a card in the conversation, at their place in the transcript: HEL-2042's
  summary, Apply, Reject, "Open full size", and the recorded outcome. Only the newest proposal is actionable.
- `/proposals/review` becomes DEV-only; the assistant stops navigating to it and to `/patch-sets/review`.
- Folded HEL-2042 notes: chevron on "Show details", nested settings as text, the helio-mcp `sort` comment, and a
  failure line when the dashboard review's Outputs list fails to load.

## Capabilities

### New Capabilities

- `assistant-proposal-outcomes`: applying and rejecting an assistant proposal from the conversation, and the recorded
  outcome.

### Modified Capabilities

- `chat-message-rendering`: the hand-off requirement now covers only pipeline and combined proposals.
- `proposal-review-summary`: the chevron, the dashboard Outputs list-load failure line and nested-object text.

## Non-goals

- HEL-2156: pipeline and combined cards, retiring their review routes, hel1585 tour, HEL-2154, combined-review notes.
- The model never applies (HEL-659); outcomes are not sent to the model.
- HEL-1655, HEL-717, HEL-721; a patch-set undo is not recorded as an outcome.

## Impact

Backend assistant routes/services/persistence and the three proposal services (prewrite/write split), one Flyway
migration, `schemas/assistant/`, a seam fixture, the assistant UI and a new slice, the dashboard and patch-set review
components, `AppRoutes.tsx`, hel666's e2e step.
