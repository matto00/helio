## Context

See proposal.md (Why). The live Output column is `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.tsx`.
Its outer component renders from `useIdleCoalesced({page, presentation, selectedStepId})`
(`hooks/useIdleCoalesced.ts`: a change is shown after 250 ms of quiet plus an idle moment, or at most 1500 ms after the
first unshown change); only a change of the selected step bypasses that and shows at once. The displayed Output is
`resolveDisplayedOutput(shown.page.draftOutputs, pick, ...)` (`state/liveOutput/resolveDisplayedOutput.ts`) and the
picker's options are `shown.page.draftOutputs`. `page` is the object `usePipelineDetailPage` returns, rebuilt on every
page render (a refused save renders the page at least twice: `saving` true/false, then the notice).

HEL-1895's screenshot (`.concertino/runs/HEL-1895/evidence/existing-light-page.png`) shows the column on "Revenue" with
the marker "updating" (`isSettling`: a newer frame exists than the one drawn) while the Outputs list no longer has
Revenue. The screenshot was taken right after the refusal notice appeared, within about a second of the delete. Two
candidate causes, not yet distinguished: (A) the coalesced view simply had not caught up yet (transient, at most
~1.5 s + idle timeout); (B) something on the refused-save path keeps the stale view, a stale pick, or the deleted
Output's rows (persistent). The draft preview client/scheduler (`services/draftPreviewClient.ts`,
`draftPreviewScheduler.ts`) is the ticket's named suspect for (B).

## Goals / Non-Goals

**Goals:** a probe-confirmed root cause; a column that never shows a deleted Output (spec delta); a red-first test.
**Non-Goals:** see proposal.md. Do not retune `QUIET_MS`/`MAX_WAIT_MS`, and do not touch draftSaveRequest/notice code.

## Decisions

**D1. Probe before fixing (systematic-debugging law).** Two probes, both recorded as committed `.txt` evidence before any
implementation change:
1. Browser probe: adapt HEL-1895's throwaway spec (`zz-hel1895-visual.spec.ts.txt`, "existing" variant) against this
   lane's servers. At the moment the refusal alert is visible, and again after 3 s, record the picker's value and
   options and the marker text. Persistent stale at 3 s means (B); stale at alert time but correct at 3 s means (A).
   Also record the same two readings with NO save (delete only), to separate "refusal" from "deletion".
2. If (B): instrument (temporary, uncommitted) the draft preview client/scheduler and the column to find which input
   still carries the deleted Output, and state the confirmed cause in tasks.md before fixing.

**D2. Fix for (A): a deletion bypasses the coalescing, like a step change already does.** In `LiveOutputColumn`, show
`fresh` instead of `coalesced` when the coalesced page's `draftOutputs` contains an Output id absent from the fresh
`draftOutputs` (the draft deleted an Output the view still holds). Cost: one extra immediate render on a deletion, a
rare discrete action, not a burst; ordinary row/config edits keep coalescing (HEL-1632's burst requirement unchanged).
Alternatives rejected: lowering `QUIET_MS` (breaks the burst contract and only shrinks the window); bypassing on any
`draftOutputs` identity change (would also bypass for Output config edits, more renders than needed); clearing state in
the save handler (the lag is not refusal-specific, so it would leave the plain-delete case broken); filtering the
shown outputs by the fresh ids while keeping stale frames (two sources of truth in one view).

**D3. Fix for (B): at the confirmed source.** The design gate approves D2 only; if the probe shows (B), the executor
fixes the confirmed source with the smallest change, records the cause and fix in tasks.md, and the evaluator/final
skeptic judge it against the spec delta. If (B)'s fix needs a product call (what to show instead), the executor raises
an ESCALATION rather than choosing.

**D4. Tests.** Red-first jest test in a new `ui/liveOutput/LiveOutputColumn.deletedOutput.test.tsx` (the existing
`LiveOutputColumn.test.tsx` is already 471 lines): render with two Outputs,
displaying X; rerender with X removed from `draftOutputs` and NO timer advance; assert the picker has no X option and X
is not rendered. Red on main, green after the fix; mutation: remove the D2 bypass (or invert its condition) -> red,
recorded. Plus one e2e spec `e2e/hel1905-*.spec.ts` covering the ticket's refused-save path (seed via API, insight reads
X, delete X, Save and run refused, assert immediately after the alert: picker not on X, no X option), red on main and
green after, both themes, desktop; phone width (390x844) if the mobile Preview tab renders the column there.

**D4a. Design-gate notes (skeptic-design-1, binding as C17/C18).** Non-retrying red assertions; >=3 probe runs per
variant with delete-to-alert ms; delete-only readings right after delete-confirm and at +3 s; inverted-comparison
mutation; share the column test harness via a small helper instead of a verbatim copy. Phone check is required
(`ui/mobile/MobilePreviewTab.tsx` renders the column).

**D5. Visual check** against the running app (lane servers, lane DB) in light and dark, desktop and phone width,
screenshots persisted to `.concertino/runs/HEL-1905/evidence/`.

## Risks / Trade-offs

- [A deletion renders the expensive view once without coalescing] -> deletions are discrete user actions; acceptable.
- [Probe timing in a headless browser differs from a human's] -> the jest test pins the behavior with fake timers,
  independent of machine speed.
- [Picker id comparison misses a created Output's remap] -> compare ids of the `draftOutputs` lists themselves (created
  Outputs keep their client id until a successful save), never via `outputPickRemap`.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` or hook-invoked script is touched.

## Planner Notes

- Self-approved: capability `pipeline-live-output-column` gets an ADDED requirement (no MODIFIED: the burst
  requirement's text still holds).
- Self-approved: new jest test file rather than growing the 471-line `LiveOutputColumn.test.tsx`.
