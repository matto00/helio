## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: the fold-in revision only (ticket.md "Added scope", proposal.md fold-in bullets, design.md D9/D10, tasks.md
group 4, the new requirement in specs/resource-folders/spec.md, and the new specs/data-pipelines-nav/spec.md). I reviewed
the uncommitted working-tree artifacts against HEAD 23ba65c21cbcc02d184092a007412faec0c09bc0 and the live code. No servers
were started.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/folders-phone-header-sheet/HEL-2078`.
  I read the lane constraints file and followed it.
- Revision diff: `git diff` on proposal/design/tasks/resource-folders spec, plus the untracked `specs/data-pipelines-nav/spec.md`.
- HEL-2095 and HEL-2097: I read them in Linear. HEL-2095's AC is copied verbatim into ticket.md.
- **D9 mechanics.** In `frontend/src/features/folders/ui/FolderedTableBodies.tsx:63-78`, the MovePicker row is a
  `folder-table__extra-row` with an unpinned `folder-table__extra-cell` (padding `0 var(--space-3) var(--space-2)`,
  FolderedTableBodies.css:191-193). The folder-level error row at :119-127 is already pinned. It does that by switching
  the cell to `folder-table__header-cell`, which gets the two-class padding reset at css:167-170, and by using
  `folder-table__pin folder-table__pin--extra`. All three overview wrappers are inline-size containers: SourceListTable.css:206,
  PipelineListTable.css:111 and ConnectorsPage.css:80, so `100cqi` resolves correctly on all three. Pinning is
  mechanically sound, and the pin's sticky `left:0` places the picker at the scroller's visible left edge at any scroll
  position. That fixes the x ≤ −110 regression skeptic-final-1.md recorded.
- **D9 touch floor (the blocking finding).**
  - The design (D9 test) and the new spec requirement ("SHALL meet the DESIGN.md §3 44px touch floor under a coarse
    pointer") both require the picker's options and Cancel to be ≥44px.
  - The live code has no touch-floor rule for either control. `.dashboard-list__move-option` (DashboardList.folders.css:184-192)
    is `padding: var(--space-1) var(--space-2)` at `--text-xs`, about 24px tall. MovePicker's Cancel reuses
    `.dashboard-list__delete-cancel-btn`, which is `height: 24px` (DashboardList.rows.css:94-95).
  - The only 44px override of that Cancel class is scoped to `.dashboard-list__folder-confirm` (folders.css:140-145), and
    the picker is not inside it.
  - `grep -rn "move-option"` finds no other rule.
  - Pinning alone therefore cannot make the planned test green. The test needs a touch-target change to the picker, but
    D9 says "Nothing else about the picker changes" and plans no such change.
  - The options sit in a `flex-wrap` row with `gap: var(--space-1)` (folders.css:170-176). A plain `.tap-expand-44`
    expander would break DESIGN.md §3 "Expander tiling" (DESIGN.md:393-406): overlapping hit bands between neighbours and
    wrapped lines. So this needs a design decision, not an implementer's guess.
- **D9 and the neighbouring tickets.**
  - The wrapper is shared: PipelineListTable, SourceListTable and ConnectorsPage/ConnectorRow all render
    FolderedTableBodies. skeptic-final-1.md:87 says the pipelines picker is already off-screen on both base and HEAD.
  - Pinning therefore *improves* the pipelines and connectors table pickers. It does not risk making them worse. D9
    phrases this as "verify those two do not get worse", which understates the effect.
  - HEL-2097's AC ("opens next to its trigger, or as a sheet that names the item") is not met by a picker pinned at the
    scroller's left edge, so HEL-2097 stays open for every surface. This does not encroach on HEL-2097's goal, but it
    changes HEL-2097's baseline.
  - HEL-2079 (focus) is untouched: the DOM order and focus handling do not change.
- **D10 root cause is plausible.**
  - `fetchPipelines` call sites: PipelinesPage.tsx:98, ResourceContextList.tsx:91-95 (idle-gated), useOutputPickerData.ts:62,
    useResourceIndexing.ts:83 (palette open-edge only), useOnboardingHost.ts:97-99 (only while the checklist is visible),
    and pipelinesSlice comments.
  - ResourceContextList mounts only through ContextListBody inside `showList`, and `showList = showRail && ...` where
    `showRail = !isPhoneShell` (App.tsx:103-104). So at ≤768px nothing loads the list on `/pipelines/:id`.
  - `fetchPipelineById` writes `currentPipeline` and never touches `items`/`status` (pipelinesSlice.ts:168-196). So the
    sheet, which reads `items` through usePickerSelection in MobileShell.tsx:24, stays empty.
  - At desktop the side list's idle-gated dispatch should cover a cold deep link. D10 does not assume the desktop half:
    it probes first, and it labels the desktop test a guard if it is not red. That is honest. The PR must then say
    HEL-2095's desktop half was already working, and not claim a red-first fix there.
- **Duplicate requests.** There is no material risk. `fetchPipelines` already has a thunk `condition` that skips
  `loading`/`succeeded` (pipelinesThunks.ts:79-82), and D10 adds an `idle` check on top. At phone width ResourceContextList
  is not mounted, so the new dispatch is the only one.
- **File sizes.**
  - Live line counts: usePickerFolders.ts 91, usePickerFolders.test.tsx 305, MobileShell.tsx 76, ResourceContextList.tsx 323,
    FolderedTableBodies.tsx 153, FolderedTableBodies.css 40.
  - The hooks themselves are not at risk.
  - usePickerFolders.test.tsx (305) is the one at risk if the D10 jest goes there. Idle/loaded × 2 kinds plus the phone
    gate is roughly 60-100 lines.
  - D10's "whichever keeps both files under ~400 lines" covers this adequately.
- **Spec deltas.**
  - `openspec/specs/data-pipelines-nav/spec.md` exists, and the ADDED requirement name is new there.
  - `openspec validate --strict` reports only pre-existing tasks.md heading warnings ("### Frontend"/"### Tests" under
    group 1, already present at HEAD). The non-strict validate is `valid`.

### Verdict: REFUTE

### Change Requests

1. **Plan the picker's touch floor, or drop the 44px assertion. D9 currently contradicts itself.**
   - D9's test and the new resource-folders requirement both demand ≥44px options and Cancel under a coarse pointer.
     Today both controls are about 24px (DashboardList.folders.css:184-192, DashboardList.rows.css:94-95), and D9 says
     nothing else about the picker changes. As written, the "drop the wrapper" mutation is not the only thing keeping the
     test red, and the executor would have to invent a touch-target design under time pressure.
   - Add a decision to design.md (D9 or a new D11) that states all of the following:
     - (a) The selectors: `.dashboard-list__move-option` and the picker's Cancel.
     - (b) The scope: only the pinned overview-table picker (for example under `.folder-table__pin`), or every MovePicker
       instance. The second choice changes the desktop side-list pickers under `(pointer: coarse)` and the dashboards
       list. Say why that is or is not acceptable next to HEL-2097.
     - (c) The technique: painted 44px rows, or expanders with a gap that satisfies DESIGN.md §3 "Expander tiling"
       (DESIGN.md:393-406) for a wrapping `gap: var(--space-1)` row, including the vertical gap between wrapped lines.
       Gate it with `(max-width: 768px), (pointer: coarse)`.
     - (d) The 1280px fine-pointer result stays unchanged.
   - Add a mutation that removes that rule and turns a named test red, and update tasks.md 4.4/4.6 to match.
   - Alternative: if the owner's fold-in is read as placement only, remove "≥44px" from the D9 test, the resource-folders
     requirement and task 4.2, and record the touch floor as a follow-up for the orchestrator. Either way, the design and
     the spec must agree.
2. **Name the exact pin markup in D9, so that "desktop unchanged" is reachable by construction.**
   - D9 must say the picker row's cell switches from `folder-table__extra-cell` to `folder-table__header-cell` (for the
     padding reset) and wraps in `folder-table__pin folder-table__pin--extra`, as the folder error row does
     (FolderedTableBodies.tsx:119-127).
   - A bare `.folder-table__pin` inside the existing padded `folder-table__extra-cell` is wrong in two ways. It keeps the
     cell's `var(--space-3)` left inset, so the 100cqi-wide pin overhangs the scroller's right edge. It also adds the
     pin's default `var(--space-1)` top padding, which moves the picker at 1280px.
   - Either way, the spec's "Desktop picker unchanged" scenario would fail.
3. **State D9's expected effect on the pipelines and connectors pickers honestly, and route it.**
   - Replace "verify those two do not get worse" with the expected result: the table pickers on `/pipelines` and
     `/connectors` move from off-screen (skeptic-final-1.md:87) to on screen at 390px.
   - Add a task (or a line in 4.4/4.7) to report this to the orchestrator for HEL-2097's ticket. Its baseline changes:
     on all three overview tables the picker is now on screen but still not next to its trigger, and the side-list
     pickers are untouched.

### Non-blocking notes

- The item-level move-error row (FolderedTableBodies.tsx:79-85) stays unpinned. At 390px, a failed move from the
  newly on-screen picker shows its error off-screen to the left. This is not a regression (the error was off-screen
  before too), but it is the same one-line wrapper. Either include it under the same fold-in reasoning, or name it in
  the PR as a known gap.
- D10: prefer a sibling hook (for example `usePickerCollectionLoad` in `shared/chrome/`, called from MobileShell) over
  adding a collection fetch to `usePickerFolders`, whose name and doc comment are about folders. Put its jest in a new
  file rather than growing usePickerFolders.test.tsx (305 lines).
- D10: gating on `idle` only means a failed list fetch leaves the phone sheet on "Build your first pipeline" with no
  retry. That is acceptable for this scope. Mention it in the PR if the probe shows it is reachable.
- D10: the phone sheet consumer for sources (`/sources/:id`) is probably already covered, because SourceDetailPage.tsx:37
  dispatches `fetchSources`. The conditional "fetchSources if the same probe shows" is fine as written.
- tasks.md: the pre-existing "### Frontend"/"### Tests" subheadings make `openspec validate --strict` warn that tasks
  2.x/3.x sit under group 1. Consider renaming them to "## 2. Frontend"/"## 3. Tests" so that strict validation is clean
  before archive.
- Task 4.2 says "red first on HEAD 23ba65c21" (in D9) but runs after the 4.1 merge. Record the red run against the
  post-merge, pre-fix commit and cite that SHA.
