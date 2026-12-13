## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 06457e1f5a234c9803cd9200da4f73d0892c953a. Review base was resolved live with
`resolve-review-base.sh` and came back as dac1cf676 (origin/main, which includes HEL-2084 and HEL-2091), so the
merged-in main commits are not part of this diff. Ticket commits: 04df3aff3 (red), d46c0a515 (fix), 74b2c3a32 (review).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned READY on branch bug/keep-focus-after-folder-move/HEL-2079.
- **Diff scope** (`git diff dac1cf676...HEAD --stat`): 31 files. The production changes are `MovePicker.tsx` and the
  new `moveFocus.ts`, plus `data-move-*` markers on six surfaces through three render sites (`ResourceContextList`,
  `DashboardListRow`/`DashboardList`/`DashboardFolderGroup`, `FolderedTableBodies` plus the opener buttons in
  `SourceListTable`/`PipelineListTable`/`ConnectorRow`) and an optional `moveFolderId` prop on `FolderHeader`. No surface
  has its own focus code. Running `grep "<MovePicker"` finds the same three JSX sites, and the phone sheet renders none.
  That makes "one fix in the shared picker" true.
- **File length:** no file is created or grown past 400 lines. The largest are MovePicker.test.tsx at 293 lines,
  ResourceContextList.tsx going from 323 to 326, and DashboardList.tsx staying at 327.
- **AC1 (after a move, focus goes to a sensible place, and design.md explains the choice):** `moveFocus.focusAfterPick`
  focuses, in order: the moved item's opener in its new place, then the destination folder's header toggle (when that
  folder is collapsed), then the list root with tabindex -1. After a failed move it re-runs the same order once the
  promise settles. The reasoning is in design.md D1, including the stated deviation for collapsed folders (the original
  opener is unmounted there). I checked this live on /sources at 1280 px. After a keyboard pick into Finance, focus was
  on `button "Move Spare source"` inside `tbody "Folder Finance"`, with `:focus-visible` true.
- **AC2 (Cancel and Escape return focus to the opener):** `MovePicker.cancel` and `onKeyDown(Escape)` call
  `focusOpenerOrRoot`. I checked Cancel live at 390 px on /connectors, a case the e2e does not cover at 390. I opened
  the picker by keyboard (Enter, then ArrowDown to "Move to…", then Enter), pressed Tab twice to reach Cancel, and
  pressed Enter. Focus went to `"Github conn actions"` with `:focus-visible` true, and the picker had closed. A keyboard
  pick at 390 px landed on that same opener inside `tbody "Folder Finance"`, fully in view.
- **AC3 (red first): I reproduced this independently.** I checked out the shipped `MovePicker.test.tsx` into a detached
  scratch worktree at base dac1cf676 (unchanged picker) and ran jest there: **11 failed, 1 passed, 12 total**. The
  failures cover open focus, Escape, Cancel, a pick to a visible folder, a pick into a collapsed folder, both
  failed-move tests, scope isolation, the root fallback and the no-markers case. The one test that passed is the
  "does not steal focus" guard, which `red-run-jest.txt` already describes as a guard rather than a proof. I removed
  the scratch worktree afterwards. The committed e2e red run (`red-run-e2e.txt`, 32 failed) is a summary, not raw
  output. 74b2c3a32 later changed the e2e specs from `.focus()` to Tab navigation (`tabTo`), so on unchanged code those
  specs now go red earlier, at the Tab step. Mutation (a) on the table e2e in `mutations.txt` carries the post-pick red.
- **AC3 (per surface, keyboard only, green):** I ran the 4 specs below together with 2 workers on lane DB
  helio_hel2079: **60 passed (2.3m)**, with no failures or flaky results.
  - `hel2079-move-focus-tables.spec.ts`: 3 tables at 1280 and 390 px for pick and Escape, Cancel at 1280, a collapsed
    destination, and a failed move.
  - `hel2079-move-focus-lists.spec.ts`: the dashboards, sources and pipelines lists for open focus, pick, Escape and
    Cancel, plus a collapsed destination and a failed move.
  - `hel2078-move-picker-pinned.spec.ts`
  - `hel2078-folder-header-pinned.spec.ts`
- **HEL-2078's 390 px specs after the main merge:** green in the run above. I then ran `hel2078-folder-header-pinned`,
  `hel2078-phone-sheet-folders` and `hel2078-desktop-unchanged` filtered to connectors, phone sheet and desktop, with
  `--repeat-each=2`: **44 passed**. The "connectors overview at 390 px, dark" test passed 3 times across my two runs.
  That spec only exercises the folder header and rename pinning, and this change touches the header with a single
  `data-move-folder` attribute, so I accept the evaluator's one-off timeout as environmental, not a regression.
- **Screen-reader naming:** the diff adds only `data-*` attributes, an `itemId` prop and `onKeyDown`/`ref`. No
  `aria-label`, `role` or text changed: the group is still `role="group"` with the same label, and option, opener and
  toggle names are unchanged. The specs locate every control by role and accessible name and pass, and live
  `activeElement` checks returned the expected names.
- **Gates:** I ran `npm ci`, then jest over the affected areas with 3 workers: **157 suites, 1238 tests, all passed**.
  `npm run typecheck` was clean, `eslint --max-warnings=0` on the changed files and new e2e files passed, and Prettier
  `--check` passed.
- **Visual and design judgment:** the only visible change is that the standard `:focus-visible` ring now appears on
  the picker's first option when it opens and on the opener after it closes. I saw this in dark theme at 1280 px
  (/sources) and light theme at 390 px (/connectors). The ring is the existing token ring (accent outline, rounded) in
  both themes, sits correctly on the 44x44 touch-floor buttons in the HEL-2078 pinned row, and is not clipped by the
  table's horizontal scroller. There is no new CSS, hardcoded value or one-off component. No console errors appeared.
  Screenshots (persisted). The first file is named "light" but was captured in dark theme, the app default before I
  switched:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2079/evidence/.concertino/scratch/HEL-2079/skeptic-shots/skeptic-hel2079-sources-picker-open-light.png`
    (dark, 1280 px, picker open, focus on "Raw")
  - `/home/matt/Development/helio/.concertino/runs/HEL-2079/evidence/.concertino/scratch/HEL-2079/skeptic-shots/sources-after-pick-dark.png`
    (dark, 1280 px, focus on "Move to" in Finance)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2079/evidence/.concertino/scratch/HEL-2079/skeptic-shots/connectors-390-picker-open-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2079/evidence/.concertino/scratch/HEL-2079/skeptic-shots/connectors-390-after-cancel-light.png`
- **Clean-up:** I deleted my throwaway user by exact id with `buildUserDeleteSql` (a re-check counted 0 rows), stopped
  servers with `stop-servers.sh` (STOPPED 7511, 10418), and removed the scratch worktree.

### Verdict: CONFIRM

### Non-blocking notes

- `red-run-e2e.txt` is a hand summary of the red run, not raw output, and it predates the `tabTo` rewrite in 74b2c3a32.
  The jest red, which I reproduced, and the e2e mutation (a) together carry the proof. Future lanes should commit raw
  output.
- The table specs cover Cancel only at 1280 px, as design D6 planned. I checked Cancel at 390 px by hand on connectors,
  and it passed.
- `focusRoot` leaves `tabindex="-1"` on the list root or table permanently after a last-resort fallback. It is harmless
  because the element is focusable only by script and not in the Tab order, but it could be removed on blur.
- `evaluation-2.md` is untracked in the worktree. The orchestrator should make sure it is committed or archived along
  with the change.
- For HEL-2097: the dashboards picker group is still named the generic "Move to" (noted in probe.md).
