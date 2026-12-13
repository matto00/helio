# HEL-2068: Check other e2e specs for the dashboard skeleton-grid crossfade race

## Description

HEL-2064 fixed a race in `hel2028-panel-groups`: while the dashboard crossfades, a `.first()` grid locator can match the
outgoing skeleton grid, whose box is null. Two more specs read grid item boxes the same way and may share the race.
Nobody has checked them yet:

- `e2e/hel1260-orphan-owner-repair.spec.ts:37`
- `e2e/hel1028-layout-undo-redo-visual-revert.spec.ts:84`

## Acceptance criteria

- [ ] For each spec, decide whether it can measure the skeleton grid. If it can, switch it to the live-grid locators
      HEL-2064 added.
- [ ] Add a JSDoc caveat to those locators: they assume `/dashboards/:id` has exactly one `.crossfade__layer` around the
      grid.
- [ ] Each changed spec passes `--repeat-each=10` with 2 workers.

## Driver brief additions (claims to verify)

- Record the per-spec reasoning, from evidence. If a spec cannot measure the skeleton, change nothing in it and say why.
- Sweep the other e2e specs for the same pattern (a `.first()`/`.nth()` react-grid-layout locator read right after a
  dashboard navigation) and list hits as follow-up candidates; fix here only if trivially the same change.
- If the race can be made red deterministically (e.g. HEL-2064's skeleton hold), use that as the mutation; else say so.
