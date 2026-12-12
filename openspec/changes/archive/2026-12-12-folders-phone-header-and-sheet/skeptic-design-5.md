## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Scope: the fold-in revision, which is uncommitted in the working tree on HEAD 23ba65c21cbcc02d184092a007412faec0c09bc0. It
covers ticket.md "Added scope", proposal.md, design.md D9/D10/D11, tasks.md group 4, the new resource-folders requirement
and specs/data-pipelines-nav/spec.md. I checked it against the live code. I started no servers.

### What I verified (with evidence)

- **Spawn-cwd guard.** It returned `READY ambient=/home/matt/Development/helio branch=bug/folders-phone-header-sheet/HEL-2078`.
  I read lane-constraints.md and followed it.
- **skeptic-design-4 CR2 (exact pin markup) is addressed.** D9 now names the cell switch from `folder-table__extra-cell`
  to `folder-table__header-cell`, plus the `folder-table__pin folder-table__pin--extra` wrapper, mirroring
  FolderedTableBodies.tsx:119-127. On `/pipelines` and `/connectors` that reproduces the old geometry exactly:
  - The old `.folder-table__extra-cell` padding is `0 var(--space-3) var(--space-2)` (FolderedTableBodies.css:38-40).
  - The new padding comes from the reset (css:14-17) plus `.folder-table__pin--extra`, which is
    `0 var(--folder-pin-pad-x, var(--space-3)) var(--space-2)` (css:28-30).
  - Neither table sets `--folder-pin-pad-*`, and neither has a bare `td` rule. Their cells use `__td` classes
    (PipelineListTable.css, ConnectorsPage.css:112).
- **On `/sources` the claim "1280px unchanged by construction" is false.** This is the surface the fold-in targets. See
  CR1.
  - `.source-list-table td` (specificity 0,1,1; SourceListTable.css:40-45) beats `.folder-table__extra-cell` (0,1,0).
    So today the sources picker cell is padded `var(--density-row-pad-y) var(--space-2)`. That is 8px top and bottom
    (theme.root.css:109) under Comfortable, and 4px under Compact (theme.appearance.css:36-39).
  - After D9 the two-class reset (0,2,0) zeroes the cell. The pin then gives top 0, bottom `var(--space-2)` and
    x `var(--space-2)`, because `.source-list-table__scroll` sets `--folder-pin-pad-x: var(--space-2)` (css:206-211).
  - Net result at 1280px: the sources picker moves up by one `--density-row-pad-y`. Under Compact its row also grows by
    4px at the bottom.
  - That contradicts D9's "unchanged by construction" and the spec scenario "Desktop picker unchanged" ("its position
    and size match the pre-change rendering"), which is written against this very picker.
  - Horizontal inset is unchanged (8px either way).
  - I found this by reading specificity and token values, not by rendering. Every input is a literal rule in the files
    cited, so I see no measurement instability to reproduce.
- **skeptic-design-4 CR1 (touch floor) is addressed in substance.** D11 names the selectors, the scope
  (`.folder-table__pin` only, so side-list and dashboards-list pickers are untouched), the technique (painted boxes),
  the touch gate `(max-width: 768px), (pointer: coarse)`, the 1280px fine-pointer result and a mutation. Tasks 4.4 and
  4.6 match it.
  - One gap remains: D11 sets only `min-height: 44px`. DESIGN.md §3 (DESIGN.md:353-355) defines the floor as 44x44, and
    the new spec requirement cites that floor.
  - `.dashboard-list__move-option` is `padding: var(--space-1) var(--space-2)` at `--text-xs` with a 1px border
    (DashboardList.folders.css:184-192). An option named with one or two characters (for example "Q1") is about 30px
    wide, so it misses the floor.
  - The planned test uses "Finance", so it would not notice. See CR2.
- **CR3 (honest effect, HEL-2097 routing) is addressed.** D9 now states that the `/pipelines` and `/connectors` pickers
  move on screen, that all three table pickers are still not next to their trigger, and that the side-list pickers are
  untouched. Task 4.4 reports the new baseline in the hand-back.
- **The non-blocking note is folded in.** D9 gives the item move-error row (FolderedTableBodies.tsx:79-85) the same
  markup. On `/sources` the same 1280px top-padding shift applies to it (CR1 covers both).
- **D10 is sound.**
  - MobileShell (app/MobileShell.tsx) is mounted at every width and is the right host.
  - `fetchPipelines` already has a `condition` that skips `loading`/`succeeded` (pipelinesThunks.ts:79-82).
  - The desktop `ResourceContextList` dispatches on `idle` (ResourceContextList.tsx:89-95), and D10 does not assume the
    desktop half works: it probes first and labels a non-red test as a guard.
  - The new hook gets its own file and jest, as skeptic-design-4 recommended.
  - The known limit (no retry from `failed`) is disclosed.
  - The spec's "No duplicate list request" scenario is reachable through the status gate plus the thunk condition.
- **Scope.** Both fold-ins trace to the owner's answer. Ticket AC, proposal, design, tasks and specs agree. HEL-2079 is
  untouched. HEL-2097's goal ("next to its trigger") is untouched, and only its baseline moves, as disclosed.
- **Spec deltas.** `openspec validate folders-phone-header-and-sheet --strict` reports `Change ... is valid`. The tasks
  headings are fixed to `## 2.`/`## 3.`. The resource-folders delta (ADDED, second requirement) and the
  data-pipelines-nav delta (ADDED) are well formed.

### Verdict: REFUTE

### Change Requests

1. **D9: keep the `/sources` picker and move-error row unchanged at 1280px.**
   - In design.md D9, replace "the 1280px rendering is unchanged by construction". State instead that on `/sources`
     the old cell padding came from `.source-list-table td` (SourceListTable.css:40-45, which out-ranks
     `.folder-table__extra-cell`): `var(--density-row-pad-y) var(--space-2)`.
   - Make the pinned extra rows reproduce that padding. One narrow way:
     - Give `.folder-table__pin--extra` padding
       `var(--folder-pin-extra-pad-top, 0) var(--folder-pin-pad-x, var(--space-3)) var(--folder-pin-extra-pad-bottom, var(--space-2))`.
     - Set both variables to `var(--density-row-pad-y)` on `.source-list-table__scroll`, next to the existing
       `--folder-pin-pad-*`.
     - Pipelines and connectors keep the defaults, so they stay byte-identical.
   - Add to task 4.4 a check at 1280px with a fine pointer: the `/sources` picker's bounding box (top, height) before
     and after, in Comfortable and Compact density.
   - Add to task 4.6 a mutation: drop the sources variables, and a named check must go red.
   - This also restores the folder-level error row on `/sources`, which the original scope already shifted the same
     way. Note that in the PR.
2. **D11: meet the floor on both axes.**
   - Add `min-width: 44px` next to `min-height: 44px` for `.folder-table__pin .dashboard-list__move-option` and the
     picker's Cancel, inside the same touch gate.
   - Make the 4.2 test's fixture include a folder with a short name (for example "Q1"). Its option must measure ≥44px
     wide and tall at 390px.
   - The D11 mutation must also turn that assertion red.

### Non-blocking notes

- D11 grows painted buttons with `min-height`. DESIGN.md §3 says not to reintroduce that on a button, and prefers an
  `::after` expander. The precedent inside this change (the folder-confirm buttons, folders.css:140-145) and
  skeptic-design-4's explicitly offered "painted 44px rows" option make this defensible for a wrapping chip row, where
  an expander would need the 16px tiling gap. Record that justification in the CSS comment, which D11 partly does
  already.
- D10: also confirm in the probe that the sheet trigger is reachable on `/pipelines/:id` at 390px before the red run, so
  that the red run fails on the list, not on navigation.
