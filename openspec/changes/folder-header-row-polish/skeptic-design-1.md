## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` READY, branch `task/folder-header-row-polish/HEL-2107`, HEAD
  `138367ac5d040dceab05e600579b8066f706736d` (main tip; change dir untracked, no code yet).
- Read ticket.md, proposal.md, design.md, tasks.md, specs/resource-folders/spec.md, specs/mobile-dashboard-sheet/spec.md.
- Both capability homes exist (`openspec/specs/resource-folders`, `openspec/specs/mobile-dashboard-sheet`; the latter
  already owns "The phone sheet groups items by folder", line 201), so the ADDED deltas are correctly placed.
- Code claims in design.md checked against the tree:
  - `FolderedTableBodies.css:24` `.folder-table__pin` padding `var(--folder-pin-pad-y, var(--space-1))
    var(--folder-pin-pad-x, var(--space-3))`: confirmed.
  - `SourceListTable.css:214-215` sets `--folder-pin-pad-y: var(--density-row-pad-y)` and `--folder-pin-pad-x:
    var(--space-2)` on `.source-list-table__scroll`: confirmed. `--density-row-pad-y` is `--space-2` (8px)
    Comfortable (`theme.root.css:109`) and `--space-1` (4px) Compact (`theme.appearance.css:38`). So by reading, the
    sources header is 2 x 4 = 8px taller only in Comfortable (60 vs 52 matches), and already equal in Compact. Still a
    hypothesis until measured, which the design correctly requires.
  - `MobileNavSheetFolders.css`: `.mobile-nav-sheet__folder-toggle` has `border: 1px solid transparent`;
    `.mobile-nav-sheet__folder-title` (the Unfiled `<h3>`, `MobileNavSheetFolderList.tsx:111`) has none, with the
    same `padding: 0 var(--space-3)`. A 1px left offset of the title is consistent. Confirmed by reading.
- Pipelines (`PipelinesPage.css:33`) and connectors (`ConnectorsPage.css:113`) item cells use
  `--density-row-pad-y`; their folder headers use the fixed `--space-1` default.
- DESIGN.md "Density (HEL-1572)" (lines ~337-349): `--density-row-pad-y` is "read by ... the section overview list
  tables". DESIGN.md "Control metrics" (line ~361): `--control-sm` 28 / `--control-md` 32.
- AC coverage: AC1 -> resource-folders requirement + tasks 1.1-1.3, 2.1; AC2 -> mobile-dashboard-sheet requirement +
  task 1.4; AC3 -> tasks 1.1/1.5 measurements.md. Red-first (2.1), mutation (2.2), neighbour specs (2.3) are all
  present. No placeholders/TBDs; no API/schema impact, correctly no contract delta.

### Verdict: REFUTE

The plan is close and mostly sound; three concrete defects in the decision rule and its stated risk need fixing in the
artifacts before execution, because the executor will follow Decision 2 literally.

### Change Requests

1. **design.md Decision 2 ignores DESIGN.md's density rule when picking the target height.** DESIGN.md (Density,
   HEL-1572) binds the section overview list tables' row padding to `--density-row-pad-y`. The sources override is the
   one place the folder header follows that token; Decision 2 prefers dropping it, which makes every folder header
   density-invariant (fixed `--space-1`) while every item row on all three tables stays density-driven. The opposite
   fix (shared default `--folder-pin-pad-y` -> `--density-row-pad-y`, so pipelines/connectors headers grow to the
   sources height in Comfortable) is equally valid against the AC and arguably closer to the standard. Required: state
   explicitly whether a folder header row follows density, cite the DESIGN.md density paragraph for the choice, and
   make that (not only the control-height tokens) part of the decision criterion recorded in measurements.md. Either
   answer is acceptable if justified; "drop the vertical override" must not be chosen by default without it.
2. **design.md Risks bullet 2 is inverted.** "Density token removal changes Compact look on sources": by the tokens,
   Compact `--density-row-pad-y` is `--space-1`, identical to the default, so removing the override changes the
   *Comfortable* sources header (8px -> 4px per side) and leaves Compact unchanged. Correct the bullet (and, if
   CR1 goes the other way, state which tables' Comfortable headers change instead).
3. **Guard coverage vs spec scenario mismatch (themes).** specs/resource-folders "Heights match at phone width and in
   Compact density" says "in the light and the dark theme", but design.md Decision 4 plans one dark pass at one size.
   Either narrow the scenario's wording to what the guard and measurements prove (e.g. theme covered by
   measurements.md, guard asserts one dark pass), or have the guard cover dark at both widths in Compact. Spec,
   design and guard must say the same thing.

### Non-blocking notes

- Compact is likely already equal on main (4px both); the red run will then fail only on Comfortable assertions. That
  is fine; tasks 2.1/2.2 should note which assertions are expected red so a green-on-main Compact case is not read as
  a broken guard.
- mobile-dashboard-sheet requirement: the Unfiled title has no chevron, and the spec aligns its text with the
  chevron's left edge (matches the ticket). The guard should name which section's sheet it opens (dashboards, sources
  or pipelines) since the scenario says "for that section".
- Consider asserting in the guard that item row heights on the three tables are unchanged versus a recorded baseline,
  since the requirement says they SHALL be unchanged; the neighbour specs in 2.3 cover widths, not row heights.
