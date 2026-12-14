## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `cac8d48a5f78862ef6ed1e725bb0d2112cc6620e`. `resolve-review-base.sh` resolved the base live to
`66ae4a2a2b2f28835cbbeec582c7564bd18a7b49` (rc 0). The code diff against that base is three files:
`FolderedTableBodies.css` (+25), `FolderedTableBodies.css.test.ts` (+28) and `e2e/hel2107-folder-header-heights.spec.ts`
(+207/-5, now 392 lines, under the ~400 limit). The merges of origin/main bring in no other change to this branch's
files. Dev server 7559, backend 10466, lane DB `helio_hel2127`. Both servers were stopped afterwards with
`stop-servers.sh` (`STOPPED ports=7559,10466`).

### What I verified (with evidence)

- **Round 1 CR1 (delete confirm and rename lost their inset) is fixed in the code, not just reworded.** The gated
  rule is now `.folder-table__header-row .folder-table__pin:not(:has(.dashboard-list__folder-confirm,
  .dashboard-list__rename-input)) { padding-block: 0 0.5px; }` (`FolderedTableBodies.css:67-70`). Commit `aec616e93`
  changes only that selector and the matching unit-test string.
  - Measured in the running app, sources table at 390 px, DARK theme, delete confirm open: row 136, pin padding 8/8,
    Confirm and Cancel each 8.5 px above the row bottom (the 8 px inset plus half the border). This is the
    pre-change look that skeptic-final-1 recorded with its padding-restore probe (135.5 px tall, 8 px gap).
    Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic2-390-sources-dark-delete.png`.
  - Rename in LIGHT theme at 390 px: the input is inset on all four sides and no longer sits on the column-header line.
    Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic2-390-sources-light-rename.png`.
  - The guard logs the same values: `M|rename|comfortable|row=61|gap=8.5|expected=8`, `M|rename|compact|row=53|gap=4.5`,
    `M|delete|comfortable|row=136|gap=8.5,8.5`, `M|delete|compact|row=128|gap=4.5,4.5`.
- **Round 1 CR2 (record task 1.5, guard the inset, show red) is met.** measurements.md has a "Rename and
  delete-confirm header states at 390 px" table (before, first fix, final). The new e2e test "rename and
  delete-confirm header insets at 390 px" asserts each control's bottom gap equals the density inset within 1 px. Red
  first: `b8002a855` commits the test and `red-run-2.txt` against the unchanged CSS (gap 1 vs 8/4, 2 failed). The fix
  lands after it, in `aec616e93`. I checked the order with `git show --stat`.
- **The `:not(:has(...))` scoping, judged on its merits.**
  - *States the header pin can hold* (`shared/folders/FolderHeader.tsx`): the resting toggle plus actions, the rename
    input, and the delete confirm. The only other content is `<InlineError>` inside the pin, and it is set only while
    renaming or confirming: rename failures keep `renaming`, delete failures keep `confirmingDelete`, and Escape and
    Cancel clear the error. So whenever the error shows, the pin keeps its inset, and no state is missed.
  - *Folder-level error row*: rendered as a separate `tr.folder-table__extra-row` with `.folder-table__pin--extra`
    (`FolderedTableBodies.tsx:126-134`). It is not matched by the header-row selector and keeps its own inset. The
    extra-row guard covers the same class.
  - *Actions menu open*: measured live. The row stays 45.5 with pin padding `0px/0.5px`. The menu is
    `position: fixed` and is not inside the pin, so it cannot change the row.
  - *Browser support*: the file already relied on `:has()` (`.folder-table__pin--extra:has(> .move-picker-sheet)`,
    HEL-2097), so this adds no new baseline. In an engine without `:has()` the whole rule is dropped, and the header
    falls back to the pre-change padded look. It degrades safely.
- **Mutation spot-checks against the FINAL code.** Each was a temporary edit reverted with `git checkout --`. The
  file's sha256 was `f94fc7e9...` before and after each one, and the tree is clean apart from the orchestrator's
  untracked reports.
  - A (new, not in the table): `.dashboard-list__rename-input` dropped from the `:has()` list. The rename/delete test
    failed 2/2 with "rename input gap 1". The delete gaps stayed 8.5/4.5, so the two states are guarded independently.
  - B (= table M4, on the final selector form): the gated rule written as bare `.folder-table__pin:not(:has(...))`. The
    extra-row tests failed 2/2 (`top=0 bottom=0.5 expected=8/4`), and the unit suite failed 1 of 15.
  - Both results match what measurements.md claims for M4/M7.
- **Gates, run fresh.**
  - jest `--testPathPatterns=FolderedTable`: 3 suites, 23 passed.
  - Root `npm run lint`: rc 0.
  - prettier `--check` on the changed files: clean.
  - `check:tokens`: OK.
  - e2e, 2 workers: `hel2107-folder-header-heights` + `hel2078-folder-header-pinned` gave 34 passed. Every `M|` line
    matches the "after" table in measurements.md: 390 px header 45.5/45/45 in both densities, toggle 44, Unfiled =
    folder at 1280 and 390, and 1280 baselines unchanged.
  - Neighbour specs, full files: `hel2078-overview-widths`, `-phone-sheet-folders`, `-move-picker-pinned`,
    `-desktop-unchanged`, `hel2106-empty-folder-width`, `hel2035-resource-folders-layout`,
    `hel2097-move-picker-hit-areas`, `hel2108-folder-move-error` gave 58 passed, 0 failed, 0 flaky. The candidate flake
    `hel2078-overview-widths:162` passed.
- **AC trace.**
  - AC1: the DESIGN.md "44px touch floor" basis and before/after tables at 390/1280, both themes and densities, are in
    measurements.md, plus the rename/confirm states.
  - AC2: `FolderedTableBodies.css:41-43` and `:72-74`. Equality is measured at every width.
  - AC3: the guard is extended and failable, as mutations A and B show.
- **Visual judgment.**
  - 390 px light, resting: folder and Unfiled headers are flush and sit sensibly against the item rows.
    `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic2-390-sources-light-resting.png`
  - 1280 px dark, resting: the Unfiled header matches the folder header, and the side list is untouched.
    `/home/matt/Development/helio/.concertino/runs/HEL-2127/evidence/.concertino/scratch/HEL-2127/skeptic2-1280-sources-dark-resting.png`
  - Tokens are used throughout. The only literal, `0.5px`, is measured and documented in place.
  - All evidence is `getBoundingClientRect`/computed-style DOM measurement or content. Nothing rests on mtime ordering.
- **Process note.** No evaluator report covers the cycle-3 code: `evaluation-2.md` reviews `0f1e052ce`, before
  `aec616e93`. To compensate, I ran the relevant gates above myself. I did not run the full jest suite, typecheck or
  the build: the cycle-3 delta is one CSS selector and one test-string change.

### Verdict: CONFIRM

### Non-blocking notes

- `design.md` Decision 2 (around line 64) still says the rename and delete-confirm header states "are also 44 px".
  That is now false: they keep the density inset (61/53 and 136/128). The spec delta and measurements.md are correct.
  A one-line fix before archive would avoid archiving a contradiction.
- `measurements.md` says the final-gate mutation list "Replaces the earlier 'Mutation checks' section", but that older
  section (run against the intermediate `padding-block: 0`) and its "90 passed" neighbour line are still there.
  Either delete them or relabel them as historical.
- Entering rename on a phone grows the header from 45.5 to 61 px, which pushes the rows below down 16 px. This is the
  accepted cost of keeping a 44 px input inset (the alternative is an edge-to-edge input on the column border). The
  decision is recorded. A possible follow-up, if it reads as jumpy on a device.
- Pre-existing and out of scope: on phone, the Unfiled title text starts at x=40 while the folder name starts at x=62
  (after the chevron). HEL-2107 aligned this in the phone sheet only.
- Gate-defect check (CON-160): no report I drilled into discloses unsound evidence mtimes. Nothing to record.
