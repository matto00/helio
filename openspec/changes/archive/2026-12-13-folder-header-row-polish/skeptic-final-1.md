## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 1846484865486662d984a2c0682f776057ba4e13 (the merge of origin/main, HEL-2104, into the branch). Base resolved
live with `resolve-review-base.sh`: 19d6203be22f60d3581b89d9b4272d3beb6810de (exit 0).

### What I verified (with evidence)

- **Diff (base...HEAD).** The product change is CSS only:
  - `FolderedTableBodies.css`: `.folder-table__pin` padding is `var(--density-row-pad-y) var(--folder-pin-pad-x, var(--space-3))`.
  - `SourceListTable.css`: drops the sources-only `--folder-pin-pad-y` override and keeps `--folder-pin-pad-x`.
  - `MobileNavSheetFolders.css`: `.mobile-nav-sheet__folder-title` gets `border: 1px solid transparent`, the same box
    as the toggle.

  Tests: the new `e2e/hel2107-folder-header-heights.spec.ts`, an updated jest CSS pin, and the
  `hel2078-desktop-unchanged` baseline y for pipelines and connectors (103 -> 107, now equal to sources; x, width and
  height unchanged). `FolderedTableBodies` is used only by the sources, pipelines and connectors tables (grep), so
  nothing outside the ticket is affected.
- **Root cause.** It is probe-confirmed in measurements.md and I reproduced it live. At 390 px, Comfortable, on the pipelines
  table, the pin's computed padding is `8px 12px` and it holds a 44 px folder toggle, so the pin is 60 px and the row
  60.5 px. The height comes from the pin padding plus the tallest control, not from the item rows' Move-to button.
- **AC1: headers are one height on all three tables at 1280 and 390, in both themes and both densities.** I ran the guard
  myself on the merged HEAD with the lane DB, dev 7539 and 2 workers. M-lines:
  - 1280 Comfortable: 45 / 44.5 / 44.5.
  - 1280 Compact: 37 / 36.5 / 36.5.
  - 390 Comfortable: 61 / 60.5 / 60.5.
  - 390 Compact: 53 / 52.5 / 52.5.

  Light and dark are identical. The item rows equal the main baselines.
- **AC2: the Unfiled title lines up.** Guard M-lines in light and dark: rows 13/13, heights 44/44, chevron 26 and
  Unfiled text 26 (red run: 25). I measured it again in the MCP browser on port 7539, light theme, with no prior dialog
  open: the title's computed border is `1px solid rgba(0, 0, 0, 0)`, chevron 26 and text 26.
- **AC3: before and after measurements recorded.** `measurements.md` has before and after tables. `red-run.txt` was
  committed in d48cbfda0, before the fix commit 02178edd6, which is the history order of the commits, not mtimes. My
  green values match the "after" table exactly.
- **Red, then green, with mutations.** The red run shows 6 failed and 4 passed on main's CSS, as the design predicted. The
  mutation record honestly notes that a uniform padding change is caught only by the jest CSS pin.
- **Neighbour geometry on the merged HEAD:** 85 passed, 0 failed, 0 flaky (4.3 m). The run covered the hel2107 guard and
  these specs, each as a full file:
  - `hel2078-overview-widths`
  - `hel2106-empty-folder-width`
  - `hel2078-desktop-unchanged`
  - `hel2078-folder-header-pinned`
  - `hel2078-phone-sheet-folders`
  - `hel2035-resource-folders-layout`
  - `hel2078-move-picker-pinned`

  HEL-2106's 840 px sources phone layout and the widths are intact. The teardown deleted the 86 throwaway users.
- **Gates, re-run by me:**
  - `node scripts/check-tokens.mjs`: OK.
  - jest `--testPathPatterns=FolderedTableBodies`: 2 suites, 17 tests passed.
  - eslint on the changed spec and test files: exit 0.
  - prettier `--check` on the changed spec and CSS: clean.

  I did not re-run the full jest suite, typecheck or the build. The frontend tree is unchanged since the evaluator's
  cycle-1 full run apart from the main merge, which is already green on main.
- **Visual judgment.** I looked at each screenshot below, at 1280 and 390, in dark and light, on sources, pipelines and
  the phone sheet:
  - The folder headers now have the same vertical rhythm on all three tables: the label, count and kebab are centred,
    and the Unfiled group rows match.
  - The phone sheet's "Unfiled" starts on the chevron column.
  - Nothing is off-pattern. There are no hardcoded values beyond the 1px transparent border, which mirrors the toggle's
    existing rule. Light and dark are at parity: the values are identical and both themes are clean visually.

  Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2107/evidence/.concertino/scratch/HEL-2107/skeptic-sources-1280-dark.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2107/evidence/.concertino/scratch/HEL-2107/skeptic-pipelines-1280-light.png`
    (the filename is wrong: the theme was still dark when I took it)
  - `/home/matt/Development/helio/.concertino/runs/HEL-2107/evidence/.concertino/scratch/HEL-2107/skeptic-pipelines-390-dark.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2107/evidence/.concertino/scratch/HEL-2107/skeptic-sources-390-light.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2107/evidence/.concertino/scratch/HEL-2107/skeptic-sheet-390-light.png`
- **Constraint C1** (headers follow `--density-row-pad-y`) is honoured, and DESIGN.md Density (HEL-1572), which binds
  the overview list tables to the density tokens, supports it.

### Verdict: CONFIRM

### Non-blocking notes

- The fix makes the pipelines and connectors headers taller in Comfortable (+8 px) rather than making the sources
  header shorter. measurements.md states this plainly, and the design gate accepted it. At 390 px the header row
  (60.5 px) is now noticeably taller than the item rows (42-52.5 px), because the 44 px touch toggle sits inside the
  8 px density padding. It is coherent with sources, which already looked like this. If the owner later wants tighter
  phone headers, a narrow-width padding rule is a separate polish ticket.
- The "chevron" alignment is measured on the svg box's left edge. The drawn stroke sits a little inside it, so visually
  "U" starts about 2 px left of the chevron stroke. It is consistent with the folder rows' own icon box and acceptable.
- Cleanup: I deleted my throwaway user (0a9d6d59-...) by exact id with `deleteUsersAndFolders`. I stopped the servers
  with `stop-servers.sh`, and ports 7539 and 10446 are free. I ran `npm ci` at the root and in `frontend/` of the
  worktree, because the root `node_modules` was absent.
