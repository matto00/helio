## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 8fb38903e471c6254552b6f8c45303e92c06ca93 (change dir untracked; artifacts read from the working tree).

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/folder-header-phone-height/HEL-2127`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/resource-folders/spec.md in full.
- **Current pin rule** (`frontend/src/features/folders/ui/FolderedTableBodies.css`): `.folder-table__pin { ... padding: var(--density-row-pad-y) var(--folder-pin-pad-x, var(--space-3)); }` — matches design Context. The 44 px `min-height` on `.dashboard-list__folder-toggle` and `.dashboard-list__folder-static-title` under `@media (max-width: 768px), (pointer: coarse)` is in `frontend/src/features/dashboards/ui/DashboardList.folders.css:130-134` — matches. So 44 + 2 x 8 (+0.5 border) = 60.5 holds arithmetically.
- **Markup** (`FolderedTableBodies.tsx:106-155`): folder header = `tr.folder-table__header-row > td > div.folder-table__pin > FolderHeader`; Unfiled = `tbody[aria-label="Unfiled"] > tr.folder-table__header-row > td > div.folder-table__pin > h3.dashboard-list__folder-static-title`. The extra rows (folder message line 129, item picker/message lines 66/86) use `div.folder-table__pin.folder-table__pin--extra` — they carry the `.folder-table__pin` class too (see Change Request 1).
- **Unfiled seed**: the existing guard's `seed()` leaves "Spare source", "Ops pipeline", "Github conn" unfiled, so each table renders the Unfiled tbody (only rendered when `unfiled.length > 0`). Design's "verify" is satisfied by the code.
- **Decision 3 sizing**: `theme/theme.base.css:2` sets `box-sizing: border-box` globally, so `min-height: var(--control-sm)` on the padded `h3` yields a 28 px box, matching a 28 px actions trigger. Hypothesis is internally consistent; the design correctly gates the fix on measurement and forbids magic offsets.
- **Decision 2 grounding — DESIGN.md lines 338-343 and 368-375**:
  - "The 44px touch floor ... Grow the box (`min-height: 44px`) for full-width list/menu rows ... A 44px row is the phone idiom and height there is legibility, not just target area." The folder disclosure is a grow-the-box row (HEL-2078 comment in DashboardList.folders.css:126-129). This is a direct basis for a 44 px phone header.
  - "Density (HEL-1572) ... the phone stack are unchanged; touch layouts keep the 44px minimum." This is a weaker basis: it states a floor, not that density padding must not add height above it — and under the gate item rows still vary by density (sources 42 / 34 px at 390, HEL-2107 baselines in the guard). So rejected option (b)'s argument ("DESIGN.md says touch layouts are governed by the 44 px minimum") overstates the text.
  - Judgment: the ticket explicitly delegates the height choice to the lane ("Decide with DESIGN.md ..."), and the "phone idiom" clause plus the sheet's 44 px folder rows give a defensible, reversible, CSS-only answer. Not a product call that needs escalation. Grounded enough.
- **Touch gate use** for a padding change: DESIGN.md line 395+ restricts the touch gate to tap-target rules. This rule is a consequence of the tap-target growth (the 44 px min-height is itself under that gate), so the same gate is correct; the design's iPad-landscape risk note is accurate.
- **Guard plan**: red-first with committed `.txt`, three single-mutation checks (gate rule removed, rule ungated, Unfiled rule removed), 1280 desktop baselines pinned to "before" numbers, 1 px tolerances, file-split threshold. Existing guard is 195 lines; budget is fine. Sound.
- **Neighbour coverage gap check**: `e2e/hel2078-move-picker-pinned.spec.ts:20` uses `viewport 1280` only (fine pointer); its extra-row inset check does not run under the touch gate.

### Verdict: REFUTE

### Change Requests

1. **Scope the touch-gated padding rule to the header pin, not every `.folder-table__pin`** (design.md Decision 2 "Rule:" paragraph, tasks.md 1.3, spec ADDED requirement). As written ("the pin's vertical padding is 0 (`padding-block: 0`)") a competent implementer can write `@media (...) { .folder-table__pin { padding-block: 0; } }`. The extra rows (`folder-table__pin folder-table__pin--extra`: folder-level error, item "Move to" picker, failed-move message) also match `.folder-table__pin`, at equal specificity to `.folder-table__pin--extra`; if the gated rule lands after the `--extra` rule (e.g. in the existing touch-gate block at the end of the file), it silently zeroes `--folder-pin-extra-pad-top/-bottom` under the gate on all three tables, including the sources table's density inset. No planned or neighbour guard would catch it: `hel2078-move-picker-pinned` measures only at 1280 fine pointer. Revise the decision to name the selector explicitly (e.g. `.folder-table__header-row .folder-table__pin` or `.folder-table__pin:not(.folder-table__pin--extra)`), state that extra-row insets are unchanged under the gate, and add one check (either in the extended guard or a CSS unit assertion in `FolderedTableBodies.css.test.ts`) that the gated rule does not apply to `--extra`, with a mutation (unscope the selector) recorded in measurements.md.

### Non-blocking notes

- Reword rejected option (b) / the Density citation in measurements.md: "touch layouts keep the 44px minimum" is a floor, not a ban on density padding above it (item rows under the gate still change with density). The load-bearing citation is the "44px row is the phone idiom" clause; say so rather than leaning on Density.
- `FolderedTableBodies.css.test.ts:16,28` reads `findRuleBody(css, ".folder-table__pin")`; with a second `.folder-table__pin`-bearing rule in a media block, confirm `findRuleBody` still returns the base rule (or match the new rule explicitly), so the unit test does not pass or fail vacuously.
- With pin padding 0 the actions trigger's 44 px `::after` expander reaches exactly the header row's top/bottom edges; fine, but worth one line in the after-measurements (no overlap into the first item row's targets).
- The Unfiled guard selector should be `tbody[aria-label='Unfiled'] tr.folder-table__header-row` (aria-label is exact "Unfiled"; the current `measureRows` only queries `^='Folder'`).
