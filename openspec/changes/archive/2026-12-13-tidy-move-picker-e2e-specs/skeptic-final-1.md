## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `5d8cb9b521b3a703858b4377a1e2096028e16c1e`. The base was resolved live with `resolve-review-base.sh`: `19d6203be22f60d3581b89d9b4272d3beb6810de`, which is origin/main.
Lane DB `helio_hel2114` was exported in the same command as `start-servers.sh` and every Playwright run. `e2e/support/db.cjs:42-47` strips `jdbc:` and reads `DB_USER`, so the JDBC form is accepted.
All runs used 2 workers and `nice -n 19`. Every mutation was reverted with `git checkout HEAD -- <file>`, and `git diff --stat HEAD` is empty. Servers were stopped with stop-servers.sh (`STOPPED ports=7546,10453`).

### What I verified (with evidence)

- **Scope.** `git diff 19d6203be...HEAD -- e2e/` touches only Pinned, Sheet, States and `e2e/support/hel2097MovePicker.ts`. No product code is touched. The other HEL-2078 specs are untouched, including `hel2078-deeplink-pipelines-list.spec.ts` (the exactly-one request), folder-header-pinned, desktop-unchanged, overview-widths and phone-sheet-folders.
- **AC 1: coverage unchanged.** I traced every assertion of the removed 390 px test (`git show origin/main:e2e/hel2078-move-picker-pinned.spec.ts`, lines 79-159) against the current Sheet:
  - The context (390x844, isMobile, hasTouch, DSF 2, both themes, all 3 tables) is at Sheet:23-28 and 47-50.
  - The seed is the same as `seedTable` (Helper:30-61), plus the Archive folder.
  - The sideways scroll (G4) is now at Sheet:57-67. It throws when there is no scroller, and it asserts the read-back `scrollLeft > 0`.
  - The opener path is `openTablePicker`.
  - The names and order are at Sheet:120-127. This subsumes the old `count === 5` check.
  - The scroller-edge checks G8/G9 are at Sheet:134-139. Sheet:84-90 measures the scroller using Pinned's walk.
  - The height floor is at :129 and the width floor (G11) at :131.
  - Filing and the Finance re-render are covered by the pick tests at Sheet:152-171, on all three tables.
  - Dropping G16 (dark-theme filing) is justified in design D1: filing is a request plus a re-render, with no theme-dependent code.
  - The 1280 px density half of Pinned is kept, and now seeds through `seedTable`. Both of its tests passed.
- **AC 2: settled at-rest read.** I reproduced the proof myself with the mutation `expect(cancelAtRest.bg).toBe(cancelRest.bg)`:
  - Against main's States, both tests went red with a mid-transition colour: `rgba(239, 236, 230, 0.898)` in light and `rgba(38, 35, 32, 0.898)` in dark, against an expected `rgba(0, 0, 0, 0)`.
  - Against HEAD's States with `--repeat-each 3`, it was 6 of 6 green (20.3 s).
  - The evaluator's control run (HEAD with only the at-rest `settled` removed, which went red) shows that `settled` is the cause of the green.
  - `settled()` (Helper:121-128) polls `:hover` and then awaits `getAnimations().finished`. It replaces `waitForTimeout(400)`.
- **AC 3: runtime.** I ran the three files back to back on main's versions (checked out temporarily, then restored): 24 passed in 1.3 m. On HEAD: 18 passed in 1.0 m. This agrees with evidence.md (1.4 m vs 59.9 s) and with the evaluator's runs (1.2 m vs 52.9 s).
- **C1: every moved assertion is failable.** I ran these mutations on the 6 geometry tests:
  - G8 (`scroller.left + 13`): 6 of 6 red, "Raw left edge inside the scroller", expected >= 13, received 12.
  - G11 (floor 1000): 6 of 6 red, received 366.
  - Group walk started at `document.body` (b2): 6 of 6 red, `no overflow-x: auto ancestor`.

  The evaluator reproduced G9 and the removed scroll (a) as red, 6 of 6 each. evidence.md records (b1) as red. These match the evidence table.
- **Gates (fresh).**
  - `prettier --check`, exit 0.
  - `eslint --max-warnings 0`, exit 0.
  - `tsc --noEmit -p e2e/tsconfig.json`, exit 0. All three ran on the 4 files.
  - Line counts: 69, 116, 259, 146.
  - Full run of the three spec files: **18 passed (1.0 m)**.
- **UI judgment:** not applicable. No `frontend/**` change was made.

### Verdict: CONFIRM

### Non-blocking notes
- In the sheet, the measured scroller (`.ui-modal__body`) spans 0..390. So G8/G9 currently coincide with the viewport checks at Sheet:132-133. They are kept because they would diverge if the sheet body were ever inset, and the evaluator also notes this.
- At 390 px, the sources geometry cell now uses the LONG name rather than "Spare source". The short name still runs through the sources pick test. This is disclosed in design D1 (G1).
- The mid-transition alpha I observed (0.898) differs from red-run.txt (0.686/0.463). This is expected timing variance, and the red result reproduces either way.
