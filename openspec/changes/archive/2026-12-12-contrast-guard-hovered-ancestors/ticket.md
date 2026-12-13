# HEL-2099: HEL-866 contrast guard passes an invisible hover state inside an already-hovered row

## Description

Found while delivering HEL-2075.

The HEL-866 hover-contrast guard reads an element's backdrop before it forces the hover state. In a table row that has
its own hover background, a focusable cell can use the same background on hover. The cell's hover is then invisible:
the contrast ratio against the hovered row is 1.00. The guard passes it anyway.

HEL-2075's executor shipped exactly that: a background wash on the audit table's id cell. The guard passed it, and
only the lane evaluator caught it. HEL-2075 then switched to an underline, and its own spec asserts that the hovered id
differs from its hovered row.

## Acceptance Criteria

- AC1: The guard reads the backdrop with every hovered ancestor in its hovered state, so a hover state that matches its
  hovered row fails.
- AC2: Red first: a fixture of a background wash inside a hovered row fails the guard on the current code, and passes
  once the guard is fixed. A visible hover state still passes.
- AC3: Every existing page the guard covers still passes, or each new failure is fixed in the same PR.

## Driver brief (claims to verify, not facts)

- Find the HEL-866 guard (spec or helper, every page it covers); read HEL-866's and HEL-2075's archived changes.
- Decide how to force ancestor hover reliably (real pointer vs CDP forced pseudo-state) and justify it in design.md;
  a real pointer naturally hovers every ancestor, so check whether that alone is the fix.
- Red first with a fixture; add a mutation reverting to the pre-hover backdrop read and show it goes red.
- New real failures are fixed in this PR, each confirmed in the running app in both themes; more than 5 surfaces
  escalates (fix-all-here / split-out) before fixing.
- HEL-2079 (other lane) may touch picker hover styles; merge main before the final gate.
