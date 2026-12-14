## Context

See proposal.md (Why). `frontend/src/shared/ui/ConfirmInline.css` lays the row out as `display: inline-flex;
align-items: center; gap: var(--space-2)` with no `flex-wrap` and no `white-space` rule on the buttons, so when the
container is narrow every flex item shrinks and the button text wraps word by word (three lines for "Save and re-read" /
"Back to editing" in the source detail panel at 390 px, measured by the HEL-2010 gates). 12 callers render it (listed in
ticket.md). One caller overrides its buttons: `RemovedPanelStackItem.css` gives `.ui-confirm-inline button` a
`--control-sm` min-height and, under the touch gate, a 44 px full-width `::after` strip expander.

## Goals / Non-Goals

**Goals:** labels never break inside a label; buttons stack as a pair under the prompt when space is short; no desktop
regression on any caller; `e2e/hel2010-source-warning-spacing.spec.ts` keeps its 12 px gap.

**Non-Goals:** label wording; adding tap expanders to callers that have none; per-caller redesigns.

## Decisions

**D1. Fix in the shared stylesheet, driven by the container, not a viewport breakpoint.** The defect is a property of
the row's available width (a 390 px viewport, but equally a narrow side panel or table cell at desktop), so the fix is
intrinsic: buttons get `white-space: nowrap` and `flex-shrink: 0`; the row gets `flex-wrap: wrap` with the existing
`--space-2` gap as both column and row gap. The prompt label stays a shrinkable item. When prompt + buttons do not fit,
flex wrapping moves the buttons onto the next line. The buttons MUST move as a PAIR (never one button beside the prompt
and the other alone below), so the two buttons are wrapped in one inner element `ui-confirm-inline__actions`
(`display: inline-flex; flex-wrap: nowrap; flex-shrink: 0; gap: var(--space-2)`) — mandatory, not optional. It is a DOM
change inside the component only; the public props and accessible names are unchanged, and every external selector
into the row is a descendant selector (verified by the design-gate skeptic), so no caller breaks. Without a label the
row holds only the wrapper, so the pair always sits side by side.

DESIGN.md compliance: `DESIGN.md:401-405` says phone-shaped LAYOUT, naming "stacking a row", stays width-gated (in
contrast to the tap-target rules, which are input-device gated by `(pointer: coarse)`). Intrinsic flex wrapping is
gated on available width, not on input device, so it is width-gated and complies. It is preferred over a viewport
breakpoint (`@media (max-width: 768px)`) because a viewport gate would miss narrow containers at desktop width and would
stack rows that fit fine on a phone. If the measured tables show a caller where the intrinsic rule changes desktop
layout for the worse, the executor records it and the skeptic judges; a viewport gate is the fallback, not the default.

Overflow: the pair wrapper never wraps, so no label-wrapping fallback is defined. Justification: the longest pairs
("Save and re-read" + "Back to editing", "Delete field data" + "Cancel", "Switch to replace" + "Cancel") must fit at
390 px; the executor records each pair's measured width at 390 px in the before table (task 1.2). If any pair is wider
than its container at 390 px, the executor stops and reports to the orchestrator before choosing a fallback.

**D2. Measure first, every caller.** Before any CSS change, the executor records a table per caller x {390 px, 1280 px}
x {light, dark}, for all 13 render sites (AgentMemoryList twice: the labelled "Clear all" toolbar and the unlabelled
per-row delete): row height, each button's rendered line count (distinct line boxes of its text, via
`Range.getClientRects()` tops, not height division), the pair's width at 390 px, and sideways overflow measured as
`document.documentElement.scrollWidth <= clientWidth` plus the nearest scroll container's `scrollWidth` (a row-vs-parent
edge comparison passes vacuously in shrink-to-fit parents, so it is not used). Every caller is reached in the running
app (all are reachable through the API: a removed panel = create pipeline/Output/panel then delete the Output;
UpsertSourceConfig = a pipeline with an upsertsource step); computed-style evidence is never a substitute, and a caller
that truly cannot be reached is raised to the orchestrator. The same table is recorded after the change. Screenshots:
BEFORE at 390 px light and dark for the reported caller; AFTER per caller at 390 px and desktop in light and dark, each
persisted with `persist-evidence.sh` at capture time and cited by `ref=` in the tables. Tables and screenshots are
evidence (`.concertino/runs/HEL-2054/evidence/`), not committed source.

**D3. Red-first e2e, kept fast.** New `e2e/hel2054-confirm-row-narrow.spec.ts`: at 390 x 844 it raises the source detail
confirm row (the reported caller, reusing the HEL-2010 spec's fixtures/helpers pattern) and asserts (a) each button
label has exactly one line box, (b) no sideways overflow (`documentElement.scrollWidth <= clientWidth`), (c) both
buttons share the same top, and (d) when the row wraps, the buttons' top is at or below the label's bottom. One more
cheap caller (e.g. API tokens revoke or agent memory) if its setup is a single API call. One theme in the assertion loop
is enough for layout; both themes are covered by the measurement table and screenshots. Red run against today's main
committed as `.txt` before the CSS change. Guards (labelled as guards, each shown failing under a mutation): a CSS-text
test pinning `white-space: nowrap` on the buttons and `flex-wrap: wrap` on the row, and a component test asserting both
buttons are children of `.ui-confirm-inline__actions`.

**D4. Keep RemovedPanelStackItem's expander tiling valid.** Its buttons carry 44 px strip expanders and its row is a
column with a 16 px gap. If the new wrapping can put its two confirm buttons on separate lines (or the pair below a
prompt), the vertical gap between their expanders must be >= 16 px or the strips overlap. The executor measures this
caller at 390 px and, if needed, adds a caller-scoped row-gap in `RemovedPanelStackItem.css`.

## Risks / Trade-offs

- [A desktop caller in a narrow cell that today shows a squeezed single-line-height row now wraps the pair below the
  prompt, growing row height] -> the after table compares desktop heights per caller; any change is listed and justified
  or reverted for that caller.
- [`white-space: nowrap` on a non-wrapping pair wider than its container overflows sideways] -> the spec forbids
  sideways overflow; pair widths at 390 px are measured first (D1, task 1.2) and a too-wide pair stops the executor
  for an orchestrator decision rather than a silent fallback.
- [`inline-flex` rows inside a parent `display: flex` row may not get a constrained width to wrap against] -> measured
  per caller; set `max-width: 100%` / `min-width: 0` on the row if a caller overflows.

## Planner Notes

- Self-approved: container-intrinsic wrapping over a viewport breakpoint (D1), with the skeptic as the judge.
- Self-approved (revised after design-gate round 1): the internal actions wrapper is mandatory; no prop or
  accessible-name change.
- ConfirmInline buttons lack tap expanders on most callers; out of scope here, noted for follow-up triage only if the
  evaluator judges it material.
