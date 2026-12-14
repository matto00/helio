## Context

See proposal.md (Why) and HEL-2110's archived change
(`openspec/changes/archive/2026-12-13-compact-spine-contrast-cell/`: design.md, measurements.md). The narrow half of
the guard lives in `e2e/support/state-surface-contrast-guard-narrow.ts` (241 lines): `NARROW_WIDTHS` (1100: /home,
/connectors; 1000: pipeline-detail with `compactSpine: true`; 768 and 390: four routes), selected by value per part
file (`narrowWidths(...)`), each cell loading through `gotoAndAwaitAppBoot` (HEL-2111). The compact-spine helpers are
in `e2e/support/state-surface-contrast-guard-compact-spine.ts` (56 lines: `seedSecondStep`, `assertCompactSpine`,
`unselectedTriggerDocId`).

HEL-2110 measured (claims to re-verify, D1): 769..1065 px compact spine (`.spine-row__select` `display: grid`),
1067..1249 px regular rows with `data-live-layout="disclosure"`, three-column (`column`) from somewhere in 1250..1268
px (`THREE_COLUMN_MIN_WIDTH` = 960 px of `.spine-body`, `useThreeColumnLayout.ts`). The Output disclosure toggle
(`.live-output__toggle`, `LiveOutputColumn.css`) renders only in `disclosure`; its hover rule (HEL-2110) is
`@media (hover: hover) { .live-output__toggle:hover { background: var(--app-surface-raised) } }`.

## Goals / Non-Goals

**Goals:** one pipeline-detail cell per theme at a measured width in the regular+disclosure band, measuring the page
both as loaded (Output collapsed) and with the Output disclosure open; loud failure if the layout, the toggle or the
open-state pane handle is not measured; red/green evidence; small, measured runtime (budget in D3b).

**Non-Goals:** any change to the 1000/1100/768/390 cells' populations; other routes at the new width; regenerating
`e2e/shard-weights.tsv` (its header forbids hand edits); refactoring `compactSpine` into a general enum.

## Decisions

**D1. Re-measure, then pick the width.** Reuse HEL-2110's probe method (a temporary, uncommitted Playwright spec, a
fresh guard user via the narrow guard's own `newCell`, pipeline detail loaded through `gotoAndAwaitAppBoot`, the
viewport stepped in place at height 900; deleted afterwards). Step 1040..1300 px in 10 px steps, then 2 px steps
around each transition. Record per step: `.pipeline-detail-page--mobile` present; `.spine-body[data-live-layout]`;
the `.spine-body__spine` content-box inline size; the `.spine-row__select` computed display; and whether
`.live-output__toggle` is visible. Write the table and both edges in `measurements.md`. Pick a round width at least
~40 px from BOTH edges of the regular+disclosure band (expected near its midpoint, about 1160). If the band is
materially different from HEL-2110's numbers, that is a finding to state, and the width follows the new numbers.
Height 900. Rejected: adding pipeline-detail to the 1100 entry (1100 sits about 35 px above the compact edge, under
the margin, and it would grow the heaviest narrow part, 1100-768, 176 s weight in `e2e/shard-weights.tsv`).

**D2. A new `NARROW_WIDTHS` entry, routes `["pipeline-detail"]`, flag `disclosureSpine: true`.** A sibling optional
field to `compactSpine` (documented on `NarrowWidth`), not an enum refactor, so the 1000 cell's code path is untouched.
The cell also calls `seedSecondStep` (one API POST) so the regular-row menu trigger of an UNSELECTED row is measured at
this width too: a cheap widening of the cell's real population, not a target assertion.

**D3. Layout and target assertions** (new helpers in a new small file
`e2e/support/state-surface-contrast-guard-disclosure-spine.ts`, or added to the compact-spine helper file if it stays
well under ~400 lines; executor's call, stated in the report). (a) After readiness: `.spine-row__select` display is
`flex` AND `.spine-body` `data-live-layout` is `disclosure`, the failure message naming the content-box width and the
layout value. (b) After probing: `.live-output__toggle` was stamped (`DOC_ID_ATTR` non-null, exactly one) and its doc
id is in a covered view; log a `[HEL-2119 guard]` line like the HEL-2110 one. The red run (D5) is the arbiter: a cell
that does not fail with the toggle hover removed does not meet the ticket.

**D3b. Expanded-disclosure pass (skeptic-design-1 CR1, option a).** The Output section is collapsed on load
(`PipelineSpineLayout.tsx` `useState(false)`), so the controls that render only while it is open (the "Resize output
pane" handle `.spine-pane-handle--disclosure`, a focusable `PaneSeparator` with its own hover rule; the toggle in its
`aria-expanded="true"` state; anything interactive in the opened Output body) are measured by no cell at any width.
The mid-width cell closes that: after the collapsed pass is fully probed and partitioned (unchanged, as every other
narrow cell), it clicks the toggle, waits for `.spine-body__live-output--open` (and for the opened body's async
content to settle, gated on a real readiness signal, not a fixed delay), then RE-STAMPS the document (`stampDocument`
again, fresh doc ids) and runs a second partition round for the open state. FINAL DECISION (cycle 2): the open pass is
scoped to the Output slot (`.spine-body__live-output`: the disclosure handle, the toggle and the opened body), probed as
one fully-sampled view (`<viewName>:output-open`) and partitioned over that slot only. Reason: re-probing all of `main`
cost about 37 s per cell against about 25 s for the slot (over the ~30 s budget), and `main` alone exceeded
`MAX_ELEMENTS_PER_VIEW` (25 vs 24). Effect on the partition guarantee: elements outside the slot are covered only by the
as-loaded pass, so the pass ENFORCES the premise that opening changes nothing outside the slot: it records an identity
list (tag, first class, aria-label) of the stamped elements outside the slot before opening and fails, naming both
counts, if the list differs after the second stamp (a new open-only control outside the slot cannot pass silently). After the open
pass, assert `.spine-pane-handle--disclosure` was stamped (exactly one) and is in a covered view of the open pass, and
that the toggle (now `aria-expanded="true"`) is too. Follow any existing multi-state precedent in
`e2e/support/state-surface-contrast-guard/routes.ts` rather than inventing a new pattern. Runtime budget (AC3): the
new cells may cost at most ~30 s each locally (the 1000 cells are ~22 s each); exceeding it is reported with the cause
and a reduction attempted (e.g. the `main`-only open pass) before handing back.

**D4. Its own part file** `e2e/state-surface-contrast-guard-narrow-<width>.spec.ts`, same shape as the 1000 part
(`mode: "parallel"`, `setTimeout(120_000)`, `registerNarrowCells(narrowWidths(<width>))`). The new file is weighted at
the median of `e2e/shard-weights.tsv` until the next regeneration; the executor reports the median, the measured
local runtime of the two cells (wall and summed), and the leg-balance effect (`node scripts/e2e-shard.mjs plan`).
Rejected: adding the width to the 1000 part (breaks per-width file naming and its shard weight).

**D5. Red/green protocol** (all mutations are Edits in the lane worktree, never committed, restored with
`git checkout -- <file>`; every run saved as a `.txt` in this change dir, written with the Write tool):
- Red: remove only the `.live-output__toggle:hover` `@media (hover: hover)` block in `LiveOutputColumn.css`; run the
  new part file (both themes) → `red-run.txt`; expected: both cells fail naming `live-output__toggle`, and nothing
  else.
- Open-state red: with only the disclosure pane handle's hover rule (`PaneSeparator.css`, the rule that applies to
  `.spine-pane-handle--disclosure` on hover) neutralised so its hover paints its backdrop (uncommitted), run the new
  part → `open-red-run.txt`; expected: fails in the `:output-open` view naming the handle. If that rule is shared with
  other pane handles, scope the mutation to the disclosure handle's selector so the failure is attributable.
- Layout mutation: set the new entry's width to a measured compact width (e.g. 1000) or a three-column width,
  uncommitted; run once → `layout-mutation-run.txt`; expected: D3(a) fails naming the content-box width and layout.
- Green: unmutated branch, both themes → `green-run.txt` (2 passed). Then re-run the 1000 part and the 1100-768 part
  once (shared support file edited) and append to `green-run.txt`.
- Commit the guard code together with `red-run.txt` (C12: the red evidence lands with the guard, before any other
  change).

**D6. Findings.** If the UNMUTATED new cell fails on a pre-existing invisible state: save that failing run as
`finding-red-run.txt` and commit it with the guard before any CSS change; if the fix is small and inside pipeline
detail's own stylesheets (a missing/insufficient hover rung, like HEL-2110's toggle), fix it here following DESIGN.md's
state rungs for its real backdrop in both themes, under `@media (hover: hover)`, and record backdrop/rung/ratios in
`measurements.md`; then D5's red run is taken after that fix. Otherwise (outside pipeline detail, or not small) stop
and report it to the orchestrator for a follow-up triage. Never narrow, exclude or move the cell to dodge a finding.

## Risks / Trade-offs

- [Band edges drift with future rail/padding/three-column changes] → margins (D1) plus D3(a)'s loud failure.
- [Median weight overstates or understates the file] → reported; corrected at the next regeneration.
- [Shared support file grows] → 241 lines today; the new assertions live in a helper file; any file past ~400 lines is
  split in this PR.
- [The pane-size store sets `--pipeline-spine-size`] → fresh user per cell; D3(a) catches it.
