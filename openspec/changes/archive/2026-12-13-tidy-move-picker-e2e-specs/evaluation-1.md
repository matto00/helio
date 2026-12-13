## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `5d8cb9b521b3a703858b4377a1e2096028e16c1e` against live base `19d6203be22f60d3581b89d9b4272d3beb6810de`
(resolve-review-base.sh). The diff touches only `e2e/` (4 files) and the change dir. Lane DB `helio_hel2114` (JDBC form;
`e2e/support/db.cjs` strips `jdbc:` and takes `DB_USER` from the env) was exported in the same command as
start-servers.sh and every Playwright run. Ran with 2 workers under `nice -n 19`. Servers stopped with stop-servers.sh.

### Phase 1: Spec Review — PASS
- AC 1 (coverage unchanged, each moved or removed guarantee listed): design.md D1 has a G1-G16 table. I checked each
  "Covered at" claim against the Sheet spec at HEAD:
  - G3, G5, G6, G7, G10, G14 and G15 are present: Sheet:43-44, the `openTablePicker` opener, the group lookup at :72-73,
    the order assertion at :118-125, :129 and :153-170.
  - G4, G8, G9 and G11 are moved in as designed: Sheet:55-67 (scroll, plus the read-back `> 0`), :84-90 (the scroller
    walk, which throws when none is found), :131 and :134-139.
  - G12 and G13 are evidence only.
  - G16 (dark-theme filing) is removed. The design gives a stated rationale for that, which is acceptable.
  - HEL-2078's deep-link and other guarantees are in untouched files.
- AC 2 (at-rest read after the transition settles, proved by mutation): red-run.txt was committed in 07a615b82,
  before the spec edit in 5d8cb9b52. The `settled()` helper waits for the `:hover` flip, then awaits the animations.
  It is used before all three Cancel reads, and the `waitForTimeout(400)` is gone. I reproduced this independently,
  see Phase 2.
- AC 3 (runtime does not grow): I measured it myself, back to back on the same machine:
  - main `19d6203be`: 24 passed, 1.2 m wall
  - this branch: 18 passed, 52.9 s wall
  - an earlier branch run: 18 passed, 58.5 s
  
  These agree with evidence.md's paired pair (1.4 m vs 59.9 s). evidence.md discloses the load variance and pairs the
  runs, so the claim is honestly measured.
- Tasks: all checked, and they match the diff. The dead helpers and imports are removed from Pinned. The header is
  rewritten and does not carry the wrong "scroller is the dialog's own" sentence.
- Scope: no product code touched, no scope creep. CONSTRAINT C1 is honoured (see the mutations below).

### Phase 2: Code Review — PASS
Gates, run fresh in WORKTREE_PATH:
- `prettier --check` on the 4 e2e files: pass
- `eslint --max-warnings 0` on the 4 files: pass
- `tsc --noEmit -p e2e/tsconfig.json`: pass
- No `frontend/**` or `backend/**` change, so the frontend and backend suites are not triggered.
- File lengths: Pinned 69, Sheet 259, States 116, Helper 146. All are under about 400 lines.

Full run of Pinned + Sheet + States, as asked, since prettier rewrote Sheet after the executor's last run: **18 passed
(58.5 s)**, and 18 passed again (52.9 s).

C1 spot-checks. Each mutation was made in a throwaway detached worktree at HEAD under the lane scratch dir, never in
WORKTREE_PATH, and the worktree was removed afterwards:
1. D4 mutation `expect(cancelAtRest.bg).toBe(cancelRest.bg)` with the fix in place, `--repeat-each 3`: **6/6 green**.
2. The same mutation, with only the at-rest `settled(cancel, false)` removed: **6/6 red**. Expected
   `rgba(0, 0, 0, 0)`, received `rgb(239, 236, 230)` in light and `rgb(38, 35, 32)` in dark. This shows `settled` is
   what makes (1) pass, not chance.
3. G9 bound `m.scroller.right - 13`: **6/6 red** ("Raw right edge inside the scroller", expected <= 377, received 378).
   This matches evidence.md.
4. Mutation (a), the `scrollLeft` assignment removed: **6/6 red** ("the table was scrolled sideways…", received 0).

Code quality:
- `settled()` is small and documented, and reuses the `atRest` animations-await idiom.
- No `any` and no dead imports.
- The scroller walk is duplicated between the opener walk and the group walk (about 4 lines each). That matches the
  design and is acceptable for an e2e spec.

### Phase 3: UI Review — N/A
No trigger path changed: no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The behaviour the
specs exercise was verified by the spec runs above.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- In the sheet, the measured scroller (`.ui-modal__body`) spans 0..390, the full viewport. So G8 and G9 currently
  coincide with the existing viewport checks (Sheet:132-133). They are not redundant by construction: they would
  diverge if the sheet body were ever inset. The executor's evidence states this openly.
