## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` READY, branch `task/folder-header-row-polish/HEL-2107`, HEAD
  `138367ac5d040dceab05e600579b8066f706736d` (main tip; only the change dir is untracked, no code yet).
- Read ticket.md, proposal.md, design.md, tasks.md (with its Standing Constraints), both spec deltas, and the
  lane's driver-constraints.md.
- Round-1 change requests, checked against the current text:
  1. CR1 (density decision): design.md Decision 2 now says explicitly that folder headers follow density. It cites
     DESIGN.md "Density (HEL-1572)" (`--density-row-pad-y` is 8px Comfortable and 4px Compact, confirmed in DESIGN.md
     around line 348), names the rejected alternative and why it was rejected, and gives an overturn rule tied to
     measurement with the control-height tokens (`--control-sm` 28 / `--control-md` 32, confirmed). tasks.md C1 and
     1.2 bind the executor to it. Resolved.
  2. CR2 (inverted risk): Risks bullet 2 now says the Comfortable headers on pipelines and connectors grow by about 4px
     a side and that Compact and the sources header do not change. Reading the tokens gives the same result: the shared
     default goes from `--space-1` to `--density-row-pad-y`, which is 4px in Compact either way. Resolved.
  3. CR3 (theme coverage): Decision 4 and task 2.1 cover all eight width x density x theme combinations. The spec
     scenario names light and dark at both widths and both densities, so the spec, the design and the guard agree.
     Resolved.
- Round-1 non-blocking notes were also taken up. Expected-red assertions are named (Decision 4 and task 2.1: the
  Comfortable headers and the Unfiled title; Compact passing on main is called out). The guard opens the sources
  section's sheet. An item-row height baseline is asserted.
- Code claims re-read in the tree:
  - `FolderedTableBodies.css` `.folder-table__pin` padding is
    `var(--folder-pin-pad-y, var(--space-1)) var(--folder-pin-pad-x, var(--space-3))`.
  - `SourceListTable.css:214-215` override the pad-y and pad-x. The extra-row pads (218-219) are separate variables,
    so dropping the pad-y override does not affect them.
  - `MobileNavSheetFolders.css`: the toggle has `border: 1px solid transparent` and the title has none. They share
    `padding: 0 var(--space-3)` and `min-height: 44px`.
  - `theme.base.css` sets a global `* { box-sizing: border-box }`, so the two are both 44px tall today and the
    mobile spec's "same height" clause holds. The only offset is the 1px left inset, which is what Decision 3
    targets. The Unfiled `<section>`/`<h3>` is at `MobileNavSheetFolderList.tsx:110-113`.
- AC trace:
  - AC1 is covered by the resource-folders requirement, tasks 1.1-1.3 and guard 2.1.
  - AC2 is covered by the mobile-dashboard-sheet requirement, task 1.4 and guard 2.1.
  - AC3 is covered by tasks 1.1 and 1.5, which record before/after in measurements.md.
  - Red-first (2.1), mutation (2.2) and neighbour geometry specs (2.3, including hel2078-overview-widths and
    hel2106-empty-folder-width) are all planned.
- Scope: CSS and one e2e spec, no API or schema change, so no contract delta is needed. HEL-2108 and the HEL-2106
  840px geometry are excluded. There are no TODO/TBD placeholders.

### Verdict: CONFIRM

### Non-blocking notes

- The ticket title frames this as the sources header being too tall. The design instead grows the pipelines and
  connectors Comfortable headers to the sources height. That is a justified density-standard choice, not drift.
  measurements.md should state it plainly so a reviewer reading the title is not surprised.
- If the item-row baseline is hardcoded px in the guard, keep a tolerance of 1px or more, as the header comparison
  does, so subpixel rounding across widths does not flake.
